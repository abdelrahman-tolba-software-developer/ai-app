import SwiftUI
import Shared

@main
struct iOSApp: App {
    init() {
        // plan §Native bridge: critical memory pressure evicts the model;
        // it reloads lazily on the next chat turn
        NotificationCenter.default.addObserver(
            forName: UIApplication.didReceiveMemoryWarningNotification,
            object: nil, queue: .main
        ) { _ in
            SharedSwiftBridge.shared.onMemoryWarning()
        }
        // Voice must not outlive the screen: stop any read-aloud and release the
        // microphone instead of leaving it open behind the app.
        NotificationCenter.default.addObserver(
            forName: UIApplication.didEnterBackgroundNotification,
            object: nil, queue: .main
        ) { _ in
            SharedSwiftBridge.shared.onBackground()
        }
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
        }
    }
}

struct ContentView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}
