import SwiftUI
import Shared

@main
struct iOSApp: App {
    init() {
        // Memory warnings are observed inside the shared module itself
        // (Platform.ios.kt registers for UIApplicationDidReceiveMemoryWarning),
        // so a second observer here fired the eviction handler twice per
        // warning and cost the turn its model.
        //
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
            // Compose's Scaffold applies the safe-area insets itself; letting
            // SwiftUI inset too painted a white band plus an empty one under
            // the status bar and above the home indicator.
            ContentView()
                .ignoresSafeArea()
        }
    }
}

struct ContentView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}
