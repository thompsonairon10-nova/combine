import AVFoundation
import Foundation

// Usage: mac-mic-record <seconds> <out.wav>
// Records from default input via AVAudioEngine, writes 16kHz mono WAV.

final class TapHandler {
    let converter: AVAudioConverter
    let outFormat: AVAudioFormat
    let file: AVAudioFile
    let hwFormat: AVAudioFormat
    var writeError: Error?

    init(converter: AVAudioConverter, outFormat: AVAudioFormat, file: AVAudioFile, hwFormat: AVAudioFormat) {
        self.converter = converter
        self.outFormat = outFormat
        self.file = file
        self.hwFormat = hwFormat
    }

    func handle(buffer: AVAudioPCMBuffer) {
        guard writeError == nil else { return }
        let scaledFrames = Double(buffer.frameLength) * 16000.0 / hwFormat.sampleRate
        let capacity = AVAudioFrameCount(scaledFrames + 4096.0)
        guard let outBuf = AVAudioPCMBuffer(pcmFormat: outFormat, frameCapacity: capacity) else { return }
        var consumed = false
        var convErr: NSError?
        let status = converter.convert(to: outBuf, error: &convErr) { inputIndex, outStatus in
            // Input block may be called again after the one buffer is consumed;
            // .noDataNow ends conversion cleanly instead of re-feeding it.
            if consumed {
                outStatus.pointee = .noDataNow
                return nil
            }
            consumed = true
            outStatus.pointee = .haveData
            return buffer
        }
        _ = status
        if outBuf.frameLength > 0 {
            do {
                try file.write(from: outBuf)
            } catch {
                writeError = error
            }
        } else if let convErr = convErr {
            writeError = convErr
        }
    }
}

func doRecord(seconds: Double, out: String) -> Int32 {
    do {
        let engine = AVAudioEngine()
        let node = engine.inputNode
        let hwFormat = node.outputFormat(forBus: 0)
        guard hwFormat.sampleRate > 0, hwFormat.channelCount > 0 else {
            fputs("no input format\n", stderr)
            return 4
        }
        guard let outFormat = AVAudioFormat(standardFormatWithSampleRate: 16000, channels: 1) else {
            fputs("unsupported output format\n", stderr)
            return 4
        }
        guard let converter = AVAudioConverter(from: hwFormat, to: outFormat) else {
            fputs("cannot create converter\n", stderr)
            return 4
        }
        let file = try AVAudioFile(forWriting: URL(fileURLWithPath: out), settings: outFormat.settings)
        let handler = TapHandler(converter: converter, outFormat: outFormat, file: file, hwFormat: hwFormat)
        let tapBlock: AVAudioNodeTapBlock = { buffer, _ in
            handler.handle(buffer: buffer)
        }
        node.installTap(onBus: 0, bufferSize: 4096, format: hwFormat, block: tapBlock)
        engine.prepare()
        try engine.start()
        Thread.sleep(forTimeInterval: seconds)
        node.removeTap(onBus: 0)
        engine.stop()
        if let writeError = handler.writeError {
            fputs("record error: \(writeError)\n", stderr)
            return 1
        }
        print("recorded \(out)")
        return 0
    } catch {
        fputs("record error: \(error)\n", stderr)
        return 1
    }
}

let args = CommandLine.arguments
guard args.count >= 3, let seconds = Double(args[1]), seconds > 0 else {
    fputs("usage: mac-mic-record <seconds> <out.wav>\n", stderr)
    exit(2)
}
let out = args[2]
let sem = DispatchSemaphore(value: 0)
var exitCode: Int32 = 0
AVCaptureDevice.requestAccess(for: .audio) { granted in
    if granted {
        exitCode = doRecord(seconds: seconds, out: out)
    } else {
        fputs("mic permission denied\n", stderr)
        exitCode = 3
    }
    sem.signal()
}
if sem.wait(timeout: .now() + seconds + 15) == .timedOut {
    fputs("record error: timed out waiting for mic permission\n", stderr)
    exitCode = 5
}
exit(exitCode)
