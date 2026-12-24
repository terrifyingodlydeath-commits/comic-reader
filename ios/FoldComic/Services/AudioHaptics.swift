import AVFoundation
import Foundation
import UIKit

/// Native iOS audio & haptic controller powered by Rust's procedural paper-rustle synthesizer.
final class AudioHaptics {
    private let sampleRate: Double = 44100
    private var engine = AVAudioEngine()
    private var player = AVAudioPlayerNode()
    private var rustleBuffer: AVAudioPCMBuffer?
    private let lightImpact = UIImpactFeedbackGenerator(style: .light)
    private let mediumImpact = UIImpactFeedbackGenerator(style: .medium)
    private var configured = false

    func prewarm() {
        lightImpact.prepare()
        mediumImpact.prepare()
        DispatchQueue.global(qos: .utility).async { [weak self] in
            guard let self else { return }
            let samples = ffiSynthesizePaperRustle(sampleRate: UInt32(self.sampleRate), intensity: 1.0)
            guard let format = AVAudioFormat(standardFormatWithSampleRate: self.sampleRate, channels: 1),
                  let buffer = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: AVAudioFrameCount(samples.count)) else {
                return
            }
            buffer.frameLength = AVAudioFrameCount(samples.count)
            if let channel = buffer.floatChannelData?[0] {
                for i in 0..<samples.count {
                    channel[i] = samples[i]
                }
            }
            DispatchQueue.main.async {
                self.rustleBuffer = buffer
                if !self.configured {
                    self.engine.attach(self.player)
                    self.engine.connect(self.player, to: self.engine.mainMixerNode, format: format)
                    self.configured = true
                }
            }
        }
    }

    func playPaperRustle() {
        guard configured, let buffer = rustleBuffer else { return }
        if !engine.isRunning {
            try? AVAudioSession.sharedInstance().setCategory(.ambient, options: [.mixWithOthers])
            try? AVAudioSession.sharedInstance().setActive(true)
            try? engine.start()
        }
        player.stop()
        player.scheduleBuffer(buffer, at: nil, options: [], completionHandler: nil)
        player.play()
    }

    func hapticTick(light: Bool = true) {
        if light {
            lightImpact.impactOccurred()
        } else {
            mediumImpact.impactOccurred()
        }
    }
}
