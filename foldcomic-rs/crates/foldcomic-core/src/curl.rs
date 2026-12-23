use crate::types::{Point2D, ReadingDirection};
use std::f32::consts::PI;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TurnSide {
    Left,
    Right,
}

#[derive(Debug, Clone)]
pub struct CurlGeometryConfig {
    pub spine_x: f32,
    pub outer_x: f32,
    pub end_x: f32,
    pub is_right_outer: bool,
    pub page_rect: [Point2D; 4],
}

/// Exact output polygons and lighting factors for a single curl frame.
#[derive(Debug, Clone)]
pub struct CurlFrameGeometry {
    pub crease_mid: Point2D,
    pub crease_normal: Point2D,
    pub progress: f32,
    pub env: f32,
    pub max_flap_depth: f32,
    pub flat_poly: Vec<Point2D>,
    pub rev_poly: Vec<Point2D>,
    pub flap_poly: Vec<Point2D>,
    pub r00: f32,
    pub r01: f32,
    pub r10: f32,
    pub r11: f32,
    pub blur_ox: f32,
    pub blur_oy: f32,
    pub has_motion_blur: bool,
}

/// Real-time 2D arbitrary-point spine-constrained page-curl physics state.
/// Direct Rust port of FOLDCOMIC's curl engine + damped spring integrator.
#[derive(Debug, Clone)]
pub struct CurlState {
    pub active: bool,
    pub animating: bool,
    pub commit_target: bool,
    pub turn_side: TurnSide,
    pub step_delta: isize,
    pub dest_slot_index: usize,
    pub anchor_x: f32,
    pub anchor_y: f32,
    pub tip_x: f32,
    pub tip_y: f32,
    pub target_tip_x: f32,
    pub target_tip_y: f32,
    pub vel_x: f32,
    pub vel_y: f32,
    pub threshold_haptic_fired: bool,
}

impl Default for CurlState {
    fn default() -> Self {
        Self {
            active: false,
            animating: false,
            commit_target: false,
            turn_side: TurnSide::Right,
            step_delta: 1,
            dest_slot_index: 0,
            anchor_x: 0.0,
            anchor_y: 0.0,
            tip_x: 0.0,
            tip_y: 0.0,
            target_tip_x: 0.0,
            target_tip_y: 0.0,
            vel_x: 0.0,
            vel_y: 0.0,
            threshold_haptic_fired: false,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SpringOutcome {
    Running,
    Commit(usize),
    Cancelled,
}

impl CurlState {
    pub fn is_busy(&self) -> bool {
        self.active || self.animating
    }

    pub fn geometry_config(
        &self,
        page_w: f32,
        page_h: f32,
        is_dual: bool,
        direction: ReadingDirection,
    ) -> CurlGeometryConfig {
        if is_dual {
            let is_right_outer = self.turn_side == TurnSide::Right;
            let page_rect = if is_right_outer {
                [
                    Point2D::new(page_w, 0.0),
                    Point2D::new(page_w * 2.0, 0.0),
                    Point2D::new(page_w * 2.0, page_h),
                    Point2D::new(page_w, page_h),
                ]
            } else {
                [
                    Point2D::new(0.0, 0.0),
                    Point2D::new(page_w, 0.0),
                    Point2D::new(page_w, page_h),
                    Point2D::new(0.0, page_h),
                ]
            };
            CurlGeometryConfig {
                spine_x: page_w,
                outer_x: if is_right_outer { page_w * 2.0 } else { 0.0 },
                end_x: if is_right_outer { 0.0 } else { page_w * 2.0 },
                is_right_outer,
                page_rect,
            }
        } else {
            let is_right_outer = direction != ReadingDirection::Rtl;
            CurlGeometryConfig {
                spine_x: if is_right_outer { 0.0 } else { page_w },
                outer_x: if is_right_outer { page_w } else { 0.0 },
                end_x: if is_right_outer { -page_w } else { page_w * 2.0 },
                is_right_outer,
                page_rect: [
                    Point2D::new(0.0, 0.0),
                    Point2D::new(page_w, 0.0),
                    Point2D::new(page_w, page_h),
                    Point2D::new(0.0, page_h),
                ],
            }
        }
    }

    pub fn rest_tip_x(&self, frame_w: f32, is_dual: bool, direction: ReadingDirection) -> f32 {
        if is_dual {
            return if self.turn_side == TurnSide::Right {
                frame_w
            } else {
                0.0
            };
        }
        if self.step_delta < 0 {
            if direction == ReadingDirection::Rtl {
                frame_w * 2.0
            } else {
                -frame_w
            }
        } else if direction == ReadingDirection::Rtl {
            0.0
        } else {
            frame_w
        }
    }

    pub fn end_tip_x(&self, frame_w: f32, is_dual: bool, direction: ReadingDirection) -> f32 {
        if is_dual {
            return if self.turn_side == TurnSide::Right {
                0.0
            } else {
                frame_w
            };
        }
        if self.step_delta < 0 {
            if direction == ReadingDirection::Rtl {
                0.0
            } else {
                frame_w
            }
        } else if direction == ReadingDirection::Rtl {
            frame_w * 2.0
        } else {
            -frame_w
        }
    }

    #[allow(clippy::too_many_arguments)]
    pub fn begin_turn(
        &mut self,
        slot_index: usize,
        slot_count: usize,
        delta: isize,
        grab_local_y: Option<f32>,
        page_w: f32,
        page_h: f32,
        is_dual: bool,
        direction: ReadingDirection,
    ) -> bool {
        let dest = slot_index as isize + delta;
        if dest < 0 || dest >= slot_count as isize || slot_count == 0 {
            return false;
        }
        self.turn_side = if is_dual {
            match (direction, delta > 0) {
                (ReadingDirection::Rtl, true) => TurnSide::Left,
                (ReadingDirection::Rtl, false) => TurnSide::Right,
                (ReadingDirection::Ltr, true) => TurnSide::Right,
                (ReadingDirection::Ltr, false) => TurnSide::Left,
            }
        } else if delta > 0 {
            TurnSide::Right
        } else {
            TurnSide::Left
        };
        self.step_delta = delta;
        self.dest_slot_index = dest as usize;
        self.commit_target = false;
        self.threshold_haptic_fired = false;
        self.vel_x = 0.0;
        self.vel_y = 0.0;

        let frame_w = if is_dual { page_w * 2.0 } else { page_w };
        let cfg = self.geometry_config(page_w, page_h, is_dual, direction);
        let default_y = page_h * 0.72;
        self.anchor_x = cfg.outer_x;
        self.anchor_y = grab_local_y.unwrap_or(default_y).clamp(0.0, page_h);

        let start_x = self.rest_tip_x(frame_w, is_dual, direction);
        self.tip_x = start_x;
        self.tip_y = self.anchor_y;
        self.target_tip_x = start_x;
        self.target_tip_y = self.anchor_y;
        true
    }

    #[allow(clippy::too_many_arguments)]
    pub fn trigger_animated_turn(
        &mut self,
        slot_index: usize,
        slot_count: usize,
        delta: isize,
        grab_local_y: Option<f32>,
        page_w: f32,
        page_h: f32,
        is_dual: bool,
        direction: ReadingDirection,
    ) -> bool {
        if !self.begin_turn(
            slot_index,
            slot_count,
            delta,
            grab_local_y,
            page_w,
            page_h,
            is_dual,
            direction,
        ) {
            return false;
        }
        let frame_w = if is_dual { page_w * 2.0 } else { page_w };
        self.active = false;
        self.animating = true;
        self.commit_target = true;
        self.target_tip_x = self.end_tip_x(frame_w, is_dual, direction);
        self.target_tip_y = self.anchor_y;
        let dir_sign = (self.target_tip_x - self.tip_x).signum();
        self.vel_x = (if dir_sign == 0.0 { 1.0 } else { dir_sign }) * page_w * 1.45;
        let edge_bias = (page_h * 0.5 - self.anchor_y) / (page_h * 0.5).max(1.0);
        self.vel_y = edge_bias * page_h * 0.65;
        true
    }

    pub fn release_drag(&mut self, page_w: f32, is_dual: bool, direction: ReadingDirection) {
        let frame_w = if is_dual { page_w * 2.0 } else { page_w };
        let progress = ((self.tip_x - self.anchor_x).abs() / (2.0 * page_w).max(1.0)).clamp(0.0, 1.0);
        let commit = progress > 0.30 || self.vel_x.abs() > page_w * 0.85;
        self.active = false;
        self.animating = true;
        self.commit_target = commit;
        self.target_tip_x = if commit {
            self.end_tip_x(frame_w, is_dual, direction)
        } else {
            self.rest_tip_x(frame_w, is_dual, direction)
        };
        self.target_tip_y = self.anchor_y;
    }

    pub fn cancel(&mut self) {
        self.active = false;
        self.animating = false;
        self.commit_target = false;
        self.vel_x = 0.0;
        self.vel_y = 0.0;
    }

    /// Advances the damped spring integrator by `dt` seconds (clamped to <= 0.032s).
    pub fn step_spring(
        &mut self,
        dt: f32,
        page_w: f32,
        page_h: f32,
        is_dual: bool,
        direction: ReadingDirection,
    ) -> SpringOutcome {
        if !self.active && !self.animating {
            return SpringOutcome::Cancelled;
        }
        let dt = dt.clamp(0.001, 0.032);
        let stiffness = if self.active { 440.0 } else { 340.0 };
        let damping = if self.active { 35.0 } else { 32.0 };

        let tx = self.target_tip_x;
        let mut ty = self.target_tip_y;

        if !self.active {
            let progress =
                ((self.tip_x - self.anchor_x).abs() / (2.0 * page_w).max(1.0)).clamp(0.0, 1.0);
            let edge_bias = (page_h * 0.5 - self.anchor_y) / (page_h * 0.5).max(1.0);
            ty = self.anchor_y + edge_bias * (progress * PI).sin() * (page_h * 0.16);
        }

        self.vel_x += ((tx - self.tip_x) * stiffness - self.vel_x * damping) * dt;
        self.vel_y += ((ty - self.tip_y) * stiffness - self.vel_y * damping) * dt;
        self.tip_x += self.vel_x * dt;
        self.tip_y += self.vel_y * dt;

        let cfg = self.geometry_config(page_w, page_h, is_dual, direction);
        let c = constrain_curl_point(
            self.tip_x,
            self.tip_y,
            self.anchor_x,
            self.anchor_y,
            cfg.spine_x,
            page_h,
            cfg.is_right_outer,
        );
        self.tip_x = c.x;
        self.tip_y = c.y;

        let dist_to_target = (self.target_tip_x - self.tip_x).hypot(self.anchor_y - self.tip_y);
        let speed = self.vel_x.hypot(self.vel_y);

        if !self.active && dist_to_target < 2.6 && speed < 36.0 {
            let outcome = if self.commit_target {
                SpringOutcome::Commit(self.dest_slot_index)
            } else {
                SpringOutcome::Cancelled
            };
            self.cancel();
            return outcome;
        }
        SpringOutcome::Running
    }

    /// Computes exact crease line, flat polygon, revealed polygon, and folded flap polygon.
    pub fn compute_frame(
        &self,
        page_w: f32,
        page_h: f32,
        is_dual: bool,
        direction: ReadingDirection,
    ) -> Option<CurlFrameGeometry> {
        let cfg = self.geometry_config(page_w, page_h, is_dual, direction);
        let ax = self.anchor_x;
        let ay = self.anchor_y;
        let p = constrain_curl_point(
            self.tip_x,
            self.tip_y,
            ax,
            ay,
            cfg.spine_x,
            page_h,
            cfg.is_right_outer,
        );
        let vx = ax - p.x;
        let vy = ay - p.y;
        let dist = vx.hypot(vy);
        if dist < 0.8 {
            return None;
        }

        let nx = vx / dist;
        let ny = vy / dist;
        let mx = (ax + p.x) * 0.5;
        let my = (ay + p.y) * 0.5;

        let progress = ((p.x - ax).abs() / (2.0 * page_w).max(1.0)).clamp(0.0, 1.0);
        let env = (progress * PI).sin();

        let flat_poly = clip_poly_half_plane(&cfg.page_rect, mx, my, nx, ny, false);
        let rev_poly = clip_poly_half_plane(&cfg.page_rect, mx, my, nx, ny, true);
        let flap_poly = reflect_poly(&rev_poly, mx, my, nx, ny);

        let mut max_flap_depth = 0.0_f32;
        for pt in &rev_poly {
            let d = (pt.x - mx) * nx + (pt.y - my) * ny;
            if d > max_flap_depth {
                max_flap_depth = d;
            }
        }

        let speed = self.vel_x.hypot(self.vel_y);
        let blur_scale = if speed > 160.0 {
            (speed * 0.013).min(22.0) / speed
        } else {
            0.0
        };

        Some(CurlFrameGeometry {
            crease_mid: Point2D::new(mx, my),
            crease_normal: Point2D::new(nx, ny),
            progress,
            env,
            max_flap_depth,
            flat_poly,
            rev_poly,
            flap_poly,
            r00: 1.0 - 2.0 * nx * nx,
            r01: -2.0 * nx * ny,
            r10: -2.0 * nx * ny,
            r11: 1.0 - 2.0 * ny * ny,
            blur_ox: self.vel_x * blur_scale,
            blur_oy: self.vel_y * blur_scale,
            has_motion_blur: blur_scale > 0.0,
        })
    }
}

/// Keeps the dragged paper corner within rigid Euclidean radii from the top and bottom spine hinges.
pub fn constrain_curl_point(
    mut px: f32,
    mut py: f32,
    ax: f32,
    ay: f32,
    spine_x: f32,
    page_h: f32,
    is_right_outer: bool,
) -> Point2D {
    if is_right_outer {
        px = px.min(ax);
    } else {
        px = px.max(ax);
    }

    let r_top = (ax - spine_x).hypot(ay);
    let r_bot = (ax - spine_x).hypot(ay - page_h);

    for _ in 0..4 {
        let dtx = px - spine_x;
        let dty = py;
        let dt = dtx.hypot(dty);
        if dt > r_top && dt > 1e-4 {
            let s = r_top / dt;
            px = spine_x + dtx * s;
            py = dty * s;
        }

        let dbx = px - spine_x;
        let dby = py - page_h;
        let db = dbx.hypot(dby);
        if db > r_bot && db > 1e-4 {
            let s = r_bot / db;
            px = spine_x + dbx * s;
            py = page_h + dby * s;
        }
    }

    if is_right_outer {
        px = px.min(ax);
    } else {
        px = px.max(ax);
    }
    Point2D::new(px, py)
}

/// Sutherland-Hodgman half-plane polygon clipper against `(X - M) · n >= 0` (or `<= 0`).
pub fn clip_poly_half_plane(
    poly: &[Point2D],
    mx: f32,
    my: f32,
    nx: f32,
    ny: f32,
    keep_positive: bool,
) -> Vec<Point2D> {
    let mut out = Vec::with_capacity(poly.len() + 2);
    let len = poly.len();
    if len == 0 {
        return out;
    }
    let sign = if keep_positive { 1.0 } else { -1.0 };

    for i in 0..len {
        let a = poly[i];
        let b = poly[(i + 1) % len];
        let da = ((a.x - mx) * nx + (a.y - my) * ny) * sign;
        let db = ((b.x - mx) * nx + (b.y - my) * ny) * sign;
        let a_in = da >= -1e-6;
        let b_in = db >= -1e-6;

        match (a_in, b_in) {
            (true, true) => out.push(b),
            (true, false) => {
                let denom = da - db;
                if denom.abs() > 1e-7 {
                    let t = da / denom;
                    out.push(Point2D::new(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t));
                }
            }
            (false, true) => {
                let denom = da - db;
                if denom.abs() > 1e-7 {
                    let t = da / denom;
                    out.push(Point2D::new(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t));
                }
                out.push(b);
            }
            (false, false) => {}
        }
    }
    out
}

/// Reflects every vertex across the crease line `(X - M) · n = 0`.
pub fn reflect_poly(poly: &[Point2D], mx: f32, my: f32, nx: f32, ny: f32) -> Vec<Point2D> {
    poly.iter()
        .map(|p| {
            let d = (p.x - mx) * nx + (p.y - my) * ny;
            Point2D::new(p.x - 2.0 * d * nx, p.y - 2.0 * d * ny)
        })
        .collect()
}

/// Reflects a single point across the crease line `(X - M) · n = 0`.
pub fn reflect_point(p: Point2D, mx: f32, my: f32, nx: f32, ny: f32) -> Point2D {
    let d = (p.x - mx) * nx + (p.y - my) * ny;
    Point2D::new(p.x - 2.0 * d * nx, p.y - 2.0 * d * ny)
}

/// Maps a point on the folded dual-page flap back to normalized `[0,1] x [0,1]` UV coordinates
/// of the opposite/back page using rigid 2D rotation + translation (zero mirroring!).
pub fn dual_flap_uv(
    flap_pt: Point2D,
    geom: &CurlFrameGeometry,
    is_right_turn: bool,
    page_w: f32,
    page_h: f32,
) -> (f32, f32) {
    // Undo reflection first to get the original point on the turning page rect
    let orig = reflect_point(
        flap_pt,
        geom.crease_mid.x,
        geom.crease_mid.y,
        geom.crease_normal.x,
        geom.crease_normal.y,
    );
    // Exact inverse of HTML's `refOriginX = isRight ? 2W : W`, `a = -r00`, `c = r01`
    let ref_origin_x = if is_right_turn { page_w * 2.0 } else { page_w };
    let u = ((ref_origin_x - orig.x) / page_w.max(1.0)).clamp(0.0, 1.0);
    let v = (orig.y / page_h.max(1.0)).clamp(0.0, 1.0);
    (u, v)
}
