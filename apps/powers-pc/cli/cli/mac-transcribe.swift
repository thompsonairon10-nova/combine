import Foundation
import Speech

// Usage: mac-transcribe <in.wav>
// Transcribes with on-device Speech recognition, prints transcript to stdout.
let args = CommandLine.arguments
guard args.count >= 2 else { fputs("usage: mac-transcribe <in.wav>\n", stderr); exit(2) }
let path = args[1]
let sem = DispatchSemaphore(value: 0)
var code: Int32 = 0
SFSpeechRecognizer.requestAuthorization { auth in
    guard auth == .authorized else { fputs("speech permission denied: \(auth)\n", stderr); code = 3; sem.signal(); return }
    guard let recognizer = SFSpeechRecognizer(locale: Locale(identifier: "en-US")) else {
        fputs("no recognizer\n", stderr); code = 4; sem.signal(); return
    }
    let request = SFSpeechURLRecognitionRequest(url: URL(fileURLWithPath: path))
    request.shouldReportPartialResults = false
    recognizer.recognitionTask(with: request) { result, error in
        if let error = error { fputs("transcribe error: \(error)\n", stderr); code = 1 }
        else if let result = result { print(result.bestTranscription.formattedString) }
        sem.signal()
    }
}
_ = sem.wait(timeout: .now() + 30)
exit(code)
