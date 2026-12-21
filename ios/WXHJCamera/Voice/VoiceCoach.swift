import AVFoundation

/// 用系统语音读出提示。只在主线程使用。
final class VoiceCoach: NSObject {
    private let synthesizer = AVSpeechSynthesizer()
    private let voice: AVSpeechSynthesisVoice?

    override init() {
        // 用户下载过“增强”或“高级”语音就用它，更像真人；否则用系统默认的普通话。
        let better = AVSpeechSynthesisVoice.speechVoices()
            .filter { $0.language == "zh-CN" && $0.quality.rawValue > AVSpeechSynthesisVoiceQuality.default.rawValue }
            .max { $0.quality.rawValue < $1.quality.rawValue }
        voice = better ?? AVSpeechSynthesisVoice(language: "zh-CN")
        super.init()
        synthesizer.delegate = self
        // playback 模式在静音开关打开时也能出声；说话时把别的音乐压低。
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .voicePrompt, options: [.duckOthers])
    }

    func say(_ text: String) {
        if synthesizer.isSpeaking { synthesizer.stopSpeaking(at: .immediate) }
        try? AVAudioSession.sharedInstance().setActive(true)
        let utterance = AVSpeechUtterance(string: text)
        utterance.voice = voice
        utterance.rate = 0.52
        synthesizer.speak(utterance)
    }

    func stop() {
        guard synthesizer.isSpeaking else { return }
        synthesizer.stopSpeaking(at: .immediate)
    }

    private func releaseAudio() {
        DispatchQueue.main.async {
            guard !self.synthesizer.isSpeaking else { return }
            // 让被压低的音乐恢复音量。
            try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        }
    }
}

extension VoiceCoach: AVSpeechSynthesizerDelegate {
    func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didFinish utterance: AVSpeechUtterance) {
        releaseAudio()
    }

    func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didCancel utterance: AVSpeechUtterance) {
        releaseAudio()
    }
}
