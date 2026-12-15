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
            SharedSwiftBridge.onMemoryWarning()
        }
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
        }
    }
}

struct ContentView: UIViewRepresentable {
    func makeUIView(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }

    func updateUIView(_ uiView: UIViewController, context: Context) {}
}
