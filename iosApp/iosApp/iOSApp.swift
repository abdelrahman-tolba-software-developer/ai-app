import SwiftUI
import UserNotifications
import Shared

@main
struct iOSApp: App {
    init() {
        // Without a delegate the system has nowhere to hand a tapped reminder
        // action, so the Kotlin entry point is never reached. Set here, in the
        // App initializer, which runs before the scene connects and therefore
        // before any notification can be delivered.
        UNUserNotificationCenter.current().delegate = ReminderNotificationDelegate.shared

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

// Hands a tapped reminder action to the shared layer.
//
// The notification centre keeps only a weak reference to its delegate, so the
// instance is retained for the process lifetime instead of being created inline.
//
// Every identifier here is one the Kotlin notifier registers
// (agent/platform/PlatformNotifier.ios.kt): the category, the four action
// identifiers — spelled exactly as the NotificationAction enum names the bridge
// parses — and the scheduleId user-info key the notifier writes. Nothing is
// invented and nothing is guessed: a response without a known action and a
// schedule identifier is dropped.
final class ReminderNotificationDelegate: NSObject, UNUserNotificationCenterDelegate {

    static let shared = ReminderNotificationDelegate()

    private static let reminderCategory = "bonsai.reminder"
    private static let scheduleIdKey = "scheduleId"
    private static let reminderActions: Set<String> = ["RUN_NOW", "SNOOZE_10", "SNOOZE_60", "DISMISS"]

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        let content = response.notification.request.content
        if content.categoryIdentifier == Self.reminderCategory,
           Self.reminderActions.contains(response.actionIdentifier),
           let scheduleId = content.userInfo[Self.scheduleIdKey] as? String {
            // The bridge resolves the action name and applies it through the gate.
            SharedSwiftBridge.shared.onNotificationAction(
                scheduleId: scheduleId,
                actionName: response.actionIdentifier
            )
        }
        completionHandler()
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        // A reminder that arrives while the app is foregrounded still shows,
        // with the alert, sound and badge the Kotlin notifier posts and asks
        // authorization for.
        completionHandler([.banner, .list, .sound, .badge])
    }
}
