use crate::types::{PageMeta, RgbaPage, SAMPLE_PAGE_H, SAMPLE_PAGE_W};
use std::f32::consts::PI;

fn esc_xml(s: &str) -> String {
    s.replace('&', "&amp;")
        .replace('<', "&lt;")
        .replace('>', "&gt;")
        .replace('"', "&quot;")
}

enum BalloonKind {
    Caption,
    Speech,
    Shout,
}

struct BalloonCfg<'a> {
    kind: BalloonKind,
    x: f32,
    y: f32,
    w: f32,
    h: f32,
    font_size: f32,
    tail: Option<(f32, f32)>,
    lines: &'a [&'a str],
}

fn draw_svg_balloon(cfg: BalloonCfg<'_>) -> String {
    let pw_total = SAMPLE_PAGE_W as f32;
    let ph_total = SAMPLE_PAGE_H as f32;
    let px = cfg.x * pw_total;
    let py = cfg.y * ph_total;
    let pw = cfg.w * pw_total;
    let ph = cfg.h * ph_total;
    let cx = px + pw * 0.5;
    let cy = py + ph * 0.5;
    let fs = cfg.font_size;
    let lh = fs * 1.24;
    let text_start_y = cy - ((cfg.lines.len().saturating_sub(1)) as f32 * lh) * 0.5 + fs * 0.34;
    let weight = if matches!(cfg.kind, BalloonKind::Shout) {
        900
    } else {
        700
    };
    let letter_spacing = if matches!(cfg.kind, BalloonKind::Caption) {
        0.4
    } else {
        0.15
    };

    let mut lines_markup = String::new();
    for (i, line) in cfg.lines.iter().enumerate() {
        let y = text_start_y + i as f32 * lh;
        lines_markup.push_str(&format!(
            r##"<text x="{cx:.1}" y="{y:.1}" text-anchor="middle" font-family="DejaVu Sans,Liberation Sans,sans-serif" font-weight="{weight}" font-size="{fs}" fill="#111115" letter-spacing="{letter_spacing}">{}</text>"##,
            esc_xml(line)
        ));
    }

    let shape = match cfg.kind {
        BalloonKind::Caption => format!(
            r##"<rect x="{:.1}" y="{:.1}" width="{:.1}" height="{:.1}" rx="5" fill="#f7eed9" stroke="#111115" stroke-width="4.5"/>"##,
            px + 3.0,
            py + 3.0,
            pw - 6.0,
            ph - 6.0
        ),
        BalloonKind::Shout => {
            let spikes = 14;
            let mut pts = Vec::with_capacity(spikes * 2);
            for i in 0..(spikes * 2) {
                let ang = (i as f32 / (spikes * 2) as f32) * PI * 2.0;
                let r_mod = if i % 2 == 0 { 1.0 } else { 0.8 };
                pts.push(format!(
                    "{:.1},{:.1}",
                    cx + ang.cos() * (pw * 0.49) * r_mod,
                    cy + ang.sin() * (ph * 0.47) * r_mod
                ));
            }
            format!(
                r##"<polygon points="{}" fill="#fff7d6" stroke="#111115" stroke-width="4.5" stroke-linejoin="miter"/>"##,
                pts.join(" ")
            )
        }
        BalloonKind::Speech => {
            let rx = (pw * 0.24).min(ph * 0.42);
            let ry = (ph * 0.42).min(44.0);
            if let Some((tail_x, tail_y)) = cfg.tail {
                let tx = tail_x * pw_total;
                let ty = tail_y * ph_total;
                let base_anchor_x = (cx + (tx - cx) * 0.22).clamp(px + 36.0, px + pw - 36.0);
                let base_anchor_y = if ty >= cy { py + ph - 10.0 } else { py + 10.0 };
                let p1x = base_anchor_x - 16.0;
                let p2x = base_anchor_x + 16.0;
                let sy = base_anchor_y - if ty >= cy { 6.0 } else { -6.0 };
                format!(
                    r##"<polygon points="{p1x:.1},{base_anchor_y:.1} {tx:.1},{ty:.1} {p2x:.1},{base_anchor_y:.1}" fill="#fbfbf8" stroke="#111115" stroke-width="4.2" stroke-linejoin="round"/><rect x="{:.1}" y="{:.1}" width="{:.1}" height="{:.1}" rx="{rx:.1}" ry="{ry:.1}" fill="#fbfbf8" stroke="#111115" stroke-width="4.2"/><polygon points="{:.1},{sy:.1} {:.1},{sy:.1} {:.1},{:.1}" fill="#fbfbf8"/>"##,
                    px + 3.0,
                    py + 3.0,
                    pw - 6.0,
                    ph - 6.0,
                    p1x + 3.0,
                    p2x - 3.0,
                    base_anchor_x + (tx - base_anchor_x) * 0.24,
                    base_anchor_y + (ty - base_anchor_y) * 0.24
                )
            } else {
                format!(
                    r##"<rect x="{:.1}" y="{:.1}" width="{:.1}" height="{:.1}" rx="{rx:.1}" ry="{ry:.1}" fill="#fbfbf8" stroke="#111115" stroke-width="4.2"/>"##,
                    px + 3.0,
                    py + 3.0,
                    pw - 6.0,
                    ph - 6.0
                )
            }
        }
    };

    format!("<g>{shape}{lines_markup}</g>")
}

fn defs_common(id: &str) -> String {
    format!(
        r##"<defs>
            <pattern id="ht-{id}" width="10" height="10" patternUnits="userSpaceOnUse" patternTransform="rotate(28)">
              <circle cx="3" cy="3" r="1.4" fill="#0d111a" opacity="0.24"/>
            </pattern>
            <pattern id="htw-{id}" width="11" height="11" patternUnits="userSpaceOnUse" patternTransform="rotate(-22)">
              <circle cx="4" cy="4" r="1.25" fill="#ffffff" opacity="0.14"/>
            </pattern>
            <linearGradient id="sky-{id}" x1="0" y1="0" x2="0" y2="1">
              <stop offset="0%" stop-color="#0b1322"/>
              <stop offset="52%" stop-color="#19334d"/>
              <stop offset="86%" stop-color="#d46f4d"/>
              <stop offset="100%" stop-color="#f3b267"/>
            </linearGradient>
            <linearGradient id="rift-{id}" x1="0" y1="0" x2="1" y2="1">
              <stop offset="0%" stop-color="#0c111d"/>
              <stop offset="48%" stop-color="#1f5d78"/>
              <stop offset="100%" stop-color="#f7c86a"/>
            </linearGradient>
          </defs>"##
    )
}

pub fn sample_page_metas() -> Vec<PageMeta> {
    (0..4)
        .map(|index| PageMeta {
            index,
            width: SAMPLE_PAGE_W,
            height: SAMPLE_PAGE_H,
        })
        .collect()
}

/// Returns the authentic inline SVG artwork for "FOLDLINE #01 — Signal at Meridian".
pub fn sample_page_svg(index: usize) -> Option<String> {
    let w = SAMPLE_PAGE_W;
    let h = SAMPLE_PAGE_H;
    match index {
        0 => Some(format!(
            r##"<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w} {h}" width="{w}" height="{h}">
              {}
              <rect width="{w}" height="{h}" fill="#f5efe2"/>
              <rect x="28" y="28" width="744" height="1144" fill="url(#sky-p1)" stroke="#111115" stroke-width="8"/>
              <rect x="28" y="28" width="744" height="1144" fill="url(#htw-p1)"/>
              <circle cx="400" cy="700" r="245" fill="#f7be6d" opacity="0.92"/>
              <circle cx="400" cy="700" r="245" fill="url(#ht-p1)"/>
              <polygon points="348,210 400,72 452,210 486,960 314,960" fill="#101520" stroke="#080a0f" stroke-width="4"/>
              <line x1="400" y1="84" x2="400" y2="960" stroke="#53c5d8" stroke-width="5" opacity="0.78"/>
              <rect x="372" y="320" width="56" height="10" fill="#f7be6d"/>
              <rect x="364" y="420" width="72" height="8" fill="#53c5d8"/>
              <rect x="356" y="520" width="88" height="8" fill="#f7be6d"/>
              <path d="M28,1172 L28,870 L95,870 L95,780 L165,780 L165,895 L235,895 L235,710 L300,710 L300,920 L500,920 L500,745 L575,745 L575,860 L645,860 L645,760 L725,760 L725,840 L772,840 L772,1172 Z" fill="#0d1118"/>
              <g fill="#f7be6d" opacity="0.82">
                <rect x="112" y="810" width="12" height="18"/><rect x="136" y="810" width="12" height="18"/>
                <rect x="252" y="742" width="14" height="22"/><rect x="274" y="782" width="14" height="22"/>
                <rect x="520" y="775" width="16" height="16"/><rect x="544" y="810" width="16" height="16"/>
                <rect x="664" y="795" width="14" height="20"/><rect x="692" y="828" width="14" height="20"/>
              </g>
              <g stroke="#e5f4ff" stroke-width="2" opacity="0.28">
                <line x1="90" y1="180" x2="40" y2="390"/><line x1="210" y1="140" x2="140" y2="410"/>
                <line x1="590" y1="190" x2="520" y2="470"/><line x1="710" y1="110" x2="640" y2="390"/>
                <line x1="680" y1="540" x2="600" y2="850"/><line x1="170" y1="560" x2="100" y2="840"/>
              </g>
              <path d="M180,1172 C190,990 242,915 312,908 L344,820 C350,792 384,782 406,796 C428,810 434,846 418,880 L402,912 C464,926 512,980 540,1172 Z" fill="#090c12"/>
              <polygon points="354,856 414,848 410,868 352,870" fill="#6ae0f5" opacity="0.9"/>
              <polygon points="444,938 518,916 558,956 482,980" fill="#1b2838" stroke="#85e9ff" stroke-width="4"/>
              <polygon points="444,938 482,980 490,956" fill="#6ae0f5" opacity="0.72"/>
              <rect x="28" y="28" width="744" height="162" fill="#0a0e16" opacity="0.92"/>
              <line x1="28" y1="190" x2="772" y2="190" stroke="#f7be6d" stroke-width="5"/>
              <text x="58" y="132" font-family="DejaVu Sans,Liberation Sans,sans-serif" font-weight="900" font-size="90" fill="#f7efe0" letter-spacing="-3">FOLDLINE</text>
              <text x="646" y="114" font-family="DejaVu Sans,Liberation Sans,sans-serif" font-weight="800" font-size="30" fill="#f7be6d">#01</text>
              <text x="62" y="169" font-family="DejaVu Sans,Liberation Sans,sans-serif" font-weight="700" font-size="21" fill="#89dce8" letter-spacing="4">SIGNAL AT MERIDIAN</text>
              <rect x="640" y="1108" width="108" height="38" fill="#0a0e16" stroke="#f7be6d" stroke-width="2.5"/>
              <text x="694" y="1134" text-anchor="middle" font-family="DejaVu Sans,Liberation Sans,sans-serif" font-weight="800" font-size="18" fill="#f7efe0">PAGE 01</text>
              {}
              {}
            </svg>"##,
            defs_common("p1"),
            draw_svg_balloon(BalloonCfg {
                kind: BalloonKind::Caption,
                x: 0.06,
                y: 0.21,
                w: 0.56,
                h: 0.095,
                font_size: 20.0,
                tail: None,
                lines: &[
                    "SECTOR 09 — 23:41 LOCAL.",
                    "THE FOLDED HORIZON OPENED",
                    "THREE MINUTES EARLY.",
                ],
            }),
            draw_svg_balloon(BalloonCfg {
                kind: BalloonKind::Speech,
                x: 0.44,
                y: 0.625,
                w: 0.48,
                h: 0.125,
                font_size: 21.0,
                tail: Some((0.47, 0.785)),
                lines: &[
                    "Mina, tell me you",
                    "brought the key—",
                    "the bridge is bending!",
                ],
            }),
        )),
        1 => Some(format!(
            r##"<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w} {h}" width="{w}" height="{h}">
              {}
              <rect width="{w}" height="{h}" fill="#f5efe2"/>
              <rect x="28" y="28" width="744" height="360" fill="#182235" stroke="#111115" stroke-width="7"/>
              <polygon points="28,28 772,28 772,250 28,290" fill="#27405d"/>
              <rect x="28" y="28" width="744" height="360" fill="url(#htw-p2)"/>
              <path d="M28,270 Q420,165 772,235" stroke="#f7be6d" stroke-width="14" fill="none"/>
              <path d="M28,270 Q420,165 772,235" stroke="#111520" stroke-width="5" fill="none"/>
              <path d="M200,388 L216,296 L246,292 L262,388 Z" fill="#090c12"/>
              <circle cx="231" cy="274" r="19" fill="#090c12"/>
              <rect x="220" y="268" width="22" height="7" fill="#6ae0f5"/>
              <path d="M560,388 L576,288 L612,286 L628,388 Z" fill="#090c12"/>
              <circle cx="593" cy="264" r="21" fill="#090c12"/>
              <rect x="580" y="259" width="24" height="7" fill="#ff7b54"/>
              <polygon points="28,412 465,412 405,786 28,786" fill="#d96a48" stroke="#111115" stroke-width="7"/>
              <polygon points="28,412 465,412 405,786 28,786" fill="url(#ht-p2)"/>
              <path d="M58,786 L108,684 L328,684 L366,786 Z" fill="#0d111a"/>
              <path d="M168,684 L216,742 L264,684" fill="#1b2636" stroke="#f7be6d" stroke-width="4"/>
              <circle cx="215" cy="590" r="118" fill="#111522"/>
              <path d="M142,598 C150,516 280,516 288,598 L272,664 C248,690 182,690 158,664 Z" fill="#f0cfb5" stroke="#111115" stroke-width="5"/>
              <path d="M134,580 C150,504 282,504 298,582 L286,554 C248,518 184,518 144,554 Z" fill="#1b2636"/>
              <polygon points="148,574 286,564 280,606 154,612" fill="#0e1b28" stroke="#111115" stroke-width="4"/>
              <line x1="166" y1="589" x2="262" y2="581" stroke="#6ae0f5" stroke-width="6"/>
              <line x1="184" y1="600" x2="226" y2="596" stroke="#ffffff" stroke-width="2" opacity="0.5"/>
              <path d="M196,650 Q218,642 238,652" stroke="#111115" stroke-width="4.5" fill="none" stroke-linecap="round"/>
              <polygon points="489,412 772,412 772,786 429,786" fill="#0c1824" stroke="#111115" stroke-width="7"/>
              <circle cx="628" cy="638" r="120" fill="none" stroke="#4fd1e5" stroke-width="4" opacity="0.5"/>
              <circle cx="628" cy="638" r="76" fill="none" stroke="#4fd1e5" stroke-width="4" opacity="0.75"/>
              <circle cx="628" cy="638" r="26" fill="#ff5e4d"/>
              <line x1="628" y1="504" x2="628" y2="770" stroke="#4fd1e5" stroke-width="2" opacity="0.5"/>
              <line x1="490" y1="638" x2="762" y2="638" stroke="#4fd1e5" stroke-width="2" opacity="0.5"/>
              <rect x="28" y="810" width="744" height="362" fill="#10131e" stroke="#111115" stroke-width="7"/>
              <polygon points="28,810 460,810 290,1172 28,1172" fill="#f7be6d"/>
              <polygon points="392,810 468,810 298,1172 190,1172" fill="#5ce1f2" opacity="0.9"/>
              <g stroke="#111115" stroke-width="6" fill="none">
                <polyline points="28,960 190,985 268,912 392,944 522,870 772,920"/>
                <polyline points="268,912 312,1022 214,1172"/>
              </g>
              <text x="54" y="1096" transform="rotate(-8 54 1096)" font-family="DejaVu Sans,Liberation Sans,sans-serif" font-weight="900" font-size="80" fill="#ffffff" stroke="#111115" stroke-width="8" paint-order="stroke">KRAAAK!</text>
              <text x="726" y="1144" text-anchor="end" font-family="DejaVu Sans,Liberation Sans,sans-serif" font-weight="800" font-size="18" fill="#f7efe0">02</text>
              {}
              {}
              {}
            </svg>"##,
            defs_common("p2"),
            draw_svg_balloon(BalloonCfg {
                kind: BalloonKind::Speech,
                x: 0.06,
                y: 0.05,
                w: 0.46,
                h: 0.115,
                font_size: 20.0,
                tail: Some((0.28, 0.2)),
                lines: &[
                    "I hear it humming",
                    "right beneath the rail.",
                    "Keep your visor down.",
                ],
            }),
            draw_svg_balloon(BalloonCfg {
                kind: BalloonKind::Speech,
                x: 0.50,
                y: 0.37,
                w: 0.43,
                h: 0.11,
                font_size: 19.0,
                tail: Some((0.44, 0.495)),
                lines: &[
                    "Wait—that ping isn't",
                    "coming from the tower.",
                    "It's behind us!",
                ],
            }),
            draw_svg_balloon(BalloonCfg {
                kind: BalloonKind::Shout,
                x: 0.54,
                y: 0.695,
                w: 0.39,
                h: 0.125,
                font_size: 25.0,
                tail: None,
                lines: &["LOOK UP!", "NOW!"],
            }),
        )),
        2 => Some(format!(
            r##"<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w} {h}" width="{w}" height="{h}">
              {}
              <rect width="{w}" height="{h}" fill="#f5efe2"/>
              <rect x="28" y="28" width="744" height="400" fill="url(#rift-p3)" stroke="#111115" stroke-width="7"/>
              <g stroke="#0e131f" stroke-width="4" opacity="0.38">
                <line x1="400" y1="228" x2="28" y2="28"/><line x1="400" y1="228" x2="220" y2="28"/>
                <line x1="400" y1="228" x2="580" y2="28"/><line x1="400" y1="228" x2="772" y2="28"/>
                <line x1="400" y1="228" x2="28" y2="428"/><line x1="400" y1="228" x2="772" y2="428"/>
              </g>
              <polygon points="400,56 544,228 400,400 256,228" fill="#ffffff" stroke="#111115" stroke-width="6"/>
              <polygon points="400,98 492,228 400,358 308,228" fill="#5ce1f2"/>
              <line x1="400" y1="44" x2="400" y2="412" stroke="#111115" stroke-width="8"/>
              <rect x="28" y="452" width="744" height="400" fill="#121826" stroke="#111115" stroke-width="7"/>
              <rect x="28" y="452" width="744" height="400" fill="url(#htw-p3)"/>
              <polygon points="28,742 772,566 772,852 28,852" fill="#e26d47"/>
              <path d="M120,780 L238,674 L350,656 L360,680 L262,718 L200,820 Z" fill="#090c12"/>
              <circle cx="242" cy="642" r="24" fill="#090c12"/>
              <path d="M680,552 L548,608 L434,650 L446,676 L562,642 L706,612 Z" fill="#090c12"/>
              <circle cx="566" cy="576" r="24" fill="#090c12"/>
              <circle cx="396" cy="664" r="34" fill="#fff7d6" opacity="0.9"/>
              <polygon points="396,608 408,652 454,664 408,676 396,720 384,676 338,664 384,652" fill="#6ae0f5" stroke="#111115" stroke-width="3"/>
              <text x="58" y="818" font-family="DejaVu Sans,Liberation Sans,sans-serif" font-weight="900" font-size="80" fill="#f7efe0" stroke="#111115" stroke-width="8" paint-order="stroke">WHOOOSH!</text>
              <rect x="28" y="876" width="744" height="296" fill="#182a3b" stroke="#111115" stroke-width="7"/>
              <path d="M28,1022 L120,1022 L120,942 L200,942 L200,1022 L320,1022 L320,906 L410,906 L410,1022 L530,1022 L530,960 L640,960 L640,1022 L772,1022" fill="#0a0f18"/>
              <path d="M28,1026 L120,1026 L120,1110 L200,1110 L200,1026 L320,1026 L320,1140 L410,1140 L410,1026 L530,1026 L530,1094 L640,1094 L640,1026 L772,1026" fill="#d46f4d" opacity="0.88"/>
              <line x1="28" y1="1024" x2="772" y2="1024" stroke="#ffffff" stroke-width="6"/>
              <text x="726" y="1144" text-anchor="end" font-family="DejaVu Sans,Liberation Sans,sans-serif" font-weight="800" font-size="18" fill="#f7efe0">03</text>
              {}
              {}
              {}
            </svg>"##,
            defs_common("p3"),
            draw_svg_balloon(BalloonCfg {
                kind: BalloonKind::Speech,
                x: 0.06,
                y: 0.055,
                w: 0.44,
                h: 0.105,
                font_size: 20.0,
                tail: Some((0.25, 0.19)),
                lines: &["The sky is folding", "right down the seam!", "Hold on!"],
            }),
            draw_svg_balloon(BalloonCfg {
                kind: BalloonKind::Speech,
                x: 0.46,
                y: 0.405,
                w: 0.47,
                h: 0.115,
                font_size: 20.0,
                tail: Some((0.56, 0.555)),
                lines: &[
                    "Not falling—it's a door.",
                    "Grab my wrist before",
                    "the frequency slips!",
                ],
            }),
            draw_svg_balloon(BalloonCfg {
                kind: BalloonKind::Caption,
                x: 0.06,
                y: 0.855,
                w: 0.52,
                h: 0.085,
                font_size: 20.0,
                tail: None,
                lines: &["AT ZERO DEGREES,", "TWO CITIES TOUCHED."],
            }),
        )),
        3 => Some(format!(
            r##"<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w} {h}" width="{w}" height="{h}">
              {}
              <rect width="{w}" height="{h}" fill="#f5efe2"/>
              <rect x="28" y="28" width="744" height="468" fill="#0d1522" stroke="#111115" stroke-width="7"/>
              <rect x="28" y="28" width="744" height="468" fill="url(#htw-p4)"/>
              <ellipse cx="290" cy="276" rx="188" ry="200" fill="#17202e" stroke="#080a0f" stroke-width="6"/>
              <path d="M126,258 C160,152 400,152 452,258 C446,356 382,402 292,402 C196,402 132,356 126,258 Z" fill="#11344d" stroke="#6ae0f5" stroke-width="5"/>
              <path d="M150,336 L195,336 L195,280 L238,280 L238,336 L278,336 L278,246 L326,246 L326,336 L380,336 L380,294 L424,294 L424,336" fill="#f7be6d" opacity="0.9"/>
              <path d="M170,224 Q280,178 402,226" stroke="#ffffff" stroke-width="7" fill="none" opacity="0.55"/>
              <rect x="28" y="520" width="744" height="652" fill="url(#sky-p4)" stroke="#111115" stroke-width="7"/>
              <ellipse cx="400" cy="870" rx="280" ry="240" fill="none" stroke="#fff7d6" stroke-width="10" opacity="0.88"/>
              <ellipse cx="400" cy="870" rx="212" ry="182" fill="none" stroke="#6ae0f5" stroke-width="8" opacity="0.82"/>
              <ellipse cx="400" cy="870" rx="140" ry="120" fill="#fff3d2"/>
              <line x1="400" y1="520" x2="400" y2="1172" stroke="#111115" stroke-width="6" opacity="0.45"/>
              <polygon points="180,1172 368,870 432,870 620,1172" fill="#0d111a"/>
              <line x1="400" y1="870" x2="400" y2="1172" stroke="#f7be6d" stroke-width="5" stroke-dasharray="16 14"/>
              <path d="M352,1060 L360,1012 L374,1012 L380,1060 Z" fill="#f7be6d"/>
              <circle cx="367" cy="998" r="9" fill="#f7be6d"/>
              <path d="M418,1060 L424,1014 L438,1014 L444,1060 Z" fill="#6ae0f5"/>
              <circle cx="431" cy="1000" r="9" fill="#6ae0f5"/>
              <text x="64" y="1136" font-family="DejaVu Sans,Liberation Sans,sans-serif" font-weight="900" font-size="40" fill="#f7efe0" stroke="#111115" stroke-width="6" paint-order="stroke">LOCKED.</text>
              {}
              {}
              {}
            </svg>"##,
            defs_common("p4"),
            draw_svg_balloon(BalloonCfg {
                kind: BalloonKind::Speech,
                x: 0.51,
                y: 0.07,
                w: 0.42,
                h: 0.115,
                font_size: 20.0,
                tail: Some((0.48, 0.225)),
                lines: &[
                    "Look at the skyline...",
                    "It isn't another city.",
                    "It's tomorrow.",
                ],
            }),
            draw_svg_balloon(BalloonCfg {
                kind: BalloonKind::Caption,
                x: 0.06,
                y: 0.465,
                w: 0.52,
                h: 0.082,
                font_size: 21.0,
                tail: None,
                lines: &["MERIDIAN LOCK: CONFIRMED."],
            }),
            draw_svg_balloon(BalloonCfg {
                kind: BalloonKind::Caption,
                x: 0.53,
                y: 0.86,
                w: 0.4,
                h: 0.075,
                font_size: 20.0,
                tail: None,
                lines: &["END OF ISSUE #01"],
            }),
        )),
        _ => None,
    }
}

/// Rasterizes one of the built-in FOLDLINE #01 SVG pages into RGBA8 pixels.
#[cfg(feature = "sample-svg")]
pub fn render_sample_page(index: usize, target_w: u32) -> Option<RgbaPage> {
    use resvg::tiny_skia::{Pixmap, Transform};
    use resvg::usvg::{Options, Tree};

    let svg = sample_page_svg(index)?;
    let mut opt = Options::default();
    opt.fontdb_mut().load_system_fonts();

    let tree = Tree::from_str(&svg, &opt).ok()?;
    let size = tree.size();
    let scale = (target_w.max(240) as f32) / size.width().max(1.0);
    let out_w = (size.width() * scale).round().max(1.0) as u32;
    let out_h = (size.height() * scale).round().max(1.0) as u32;

    let mut pixmap = Pixmap::new(out_w, out_h)?;
    resvg::render(
        &tree,
        Transform::from_scale(scale, scale),
        &mut pixmap.as_mut(),
    );
    // tiny-skia stores premultiplied RGBA; convert to straight RGBA8
    let mut pixels = pixmap.take();
    for px in pixels.as_chunks_mut::<4>().0 {
        let a = px[3];
        if a > 0 && a < 255 {
            let af = a as f32 / 255.0;
            px[0] = ((px[0] as f32 / af).round().min(255.0)) as u8;
            px[1] = ((px[1] as f32 / af).round().min(255.0)) as u8;
            px[2] = ((px[2] as f32 / af).round().min(255.0)) as u8;
        }
    }
    Some(RgbaPage::new(out_w, out_h, pixels))
}

#[cfg(not(feature = "sample-svg"))]
pub fn render_sample_page(index: usize, target_w: u32) -> Option<RgbaPage> {
    if index >= 4 {
        return None;
    }
    let w = target_w.max(240);
    let h = ((w as f32) * (SAMPLE_PAGE_H as f32 / SAMPLE_PAGE_W as f32)).round() as u32;
    let mut pixels = vec![0u8; (w * h * 4) as usize];
    for y in 0..h {
        let t = y as f32 / h.max(1) as f32;
        let r = (18.0 + t * 210.0).min(255.0) as u8;
        let g = (24.0 + t * 110.0).min(255.0) as u8;
        let b = (40.0 + (1.0 - t) * 140.0).min(255.0) as u8;
        for x in 0..w {
            let idx = ((y * w + x) * 4) as usize;
            pixels[idx] = r;
            pixels[idx + 1] = g;
            pixels[idx + 2] = b;
            pixels[idx + 3] = 255;
        }
    }
    Some(RgbaPage::new(w, h, pixels))
}
