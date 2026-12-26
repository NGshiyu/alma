import SwiftUI
import XCTest
@testable import Alma

/// A sheet from a window of its own (postmortem/593): what is asked for is
/// what is on the screen, however it is opened and closed, and nothing is
/// left over the app afterwards.
@MainActor
final class ApartSheetTests: XCTestCase {
    @Observable final class Asked { var open = false; var over = false; var phase = ScenePhase.active; var word = "first"; var chat = true }

    private struct Page: View {
        let asked: Asked
        @Environment(\.dismiss) private var dismiss
        @Environment(\.scenePhase) private var phase
        static var leave: (() -> Void)?
        static var phase: ScenePhase?
        var body: some View {
            Color.gray
                .onAppear { Self.leave = { dismiss() }; Self.phase = phase }
                .onChange(of: phase) { Self.phase = $1 }
                .sheet(isPresented: Bindable(asked).over) { Text("Over") }
        }
    }

    private struct Home: View {
        let asked: Asked
        let stage: SheetStage
        var body: some View {
            Color.white.apartSheet(isPresented: Bindable(asked).open, stage: stage) {
                Page(asked: asked)
            }
            // A window made by a test has no phase of its own.
            .environment(\.scenePhase, asked.phase)
        }
    }

    /// Chats, each with a sheet of its own and something only it keeps.
    private final class Kept {}
    private struct Chats: View {
        let asked: Asked
        var body: some View {
            HStack {
                if asked.chat { Chat(asked: asked, kept: Kept()) }
                Color.white.apartSheet(isPresented: .constant(false)) { Text("Another") }
            }
        }
    }
    private struct Chat: View {
        let asked: Asked
        @State var kept: Kept
        static weak var last: Kept?
        static var shown: String?
        var body: some View {
            let word = asked.word
            Color.white
                .onAppear { Self.last = kept }
                .apartSheet(isPresented: Bindable(asked).open, size: .half) { [kept] in
                    Text(word).onChange(of: word, initial: true) { Self.shown = $1; _ = kept }
                }
        }
    }
    private func showChats() {
        window.rootViewController = UIHostingController(rootView: Chats(asked: asked).environment(AppModel()))
        pause(0.3)
    }

    private var window: UIWindow!
    private let asked = Asked()
    private let stage = SheetStage()

    override func setUp() async throws {
        try XCTSkipUnless(SheetStage.applies, "plain phones from iOS 26 on")
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.first as? UIWindowScene)
        window = UIWindow(windowScene: scene)
        window.overrideUserInterfaceStyle = .dark
        window.rootViewController = UIHostingController(rootView: Home(asked: asked, stage: stage).environment(AppModel()))
        window.makeKeyAndVisible()
        pause(0.4)
    }

    override func tearDown() async throws {
        window?.isHidden = true
        window = nil
    }

    private func pause(_ seconds: TimeInterval) { RunLoop.main.run(until: Date().addingTimeInterval(seconds)) }
    /// Windows over the page's own that take part in the screen.
    private var above: [UIWindow] {
        (window.windowScene?.windows ?? []).filter { !$0.isHidden && $0.windowLevel == window.windowLevel + 1 && $0 !== window }
    }
    private func wait(_ what: String, _ seconds: TimeInterval = 3, until done: () -> Bool) {
        let end = Date().addingTimeInterval(seconds)
        while !done(), Date() < end { pause(0.02) }
        XCTAssertTrue(done(), what)
    }

    func testItOpensAboveAndClosesFromTheApp() {
        asked.open = true
        wait("on the screen") { above.count == 1 && above[0].rootViewController?.presentedViewController?.isBeingPresented == false }
        XCTAssertTrue(above[0].isKeyWindow)
        XCTAssertNil(window.rootViewController?.presentedViewController, "the page behind isn't told of it")
        XCTAssertEqual(above[0].traitCollection.userInterfaceStyle, .dark, "the app's own look, not the phone's")
        XCTAssertEqual(Page.phase, .active)
        asked.phase = .inactive
        wait("the page hears the app being left") { Page.phase == .inactive }
        asked.open = false
        wait("nothing left over the app") { above.isEmpty }
        XCTAssertTrue(window.isKeyWindow)
    }

    func testDoneOnThePageIsHeardAtOnce() {
        asked.open = true
        wait("on the screen") { above.first?.rootViewController?.presentedViewController?.isBeingPresented == false }
        Page.leave?()
        wait("the app knows while it is still going", 0.4) { !asked.open }
        XCTAssertFalse(above.first?.isUserInteractionEnabled ?? false, "the page behind takes touches again")
        wait("gone") { above.isEmpty }
        // And again: one that went by itself can be opened like the first.
        asked.open = true
        wait("a second time") { above.count == 1 }
        asked.open = false
        wait("gone again") { above.isEmpty }
    }

    func testClosedWhileStillComingUp() {
        asked.open = true
        wait("on its way") { above.first?.rootViewController?.presentedViewController != nil }
        pause(0.05)
        asked.open = false
        wait("nothing left over the app") { above.isEmpty }
        pause(0.5)
        XCTAssertTrue(above.isEmpty)
        XCTAssertFalse(asked.open)
    }

    func testOpenedAgainWhileTheLastOneGoes() {
        asked.open = true
        wait("on the screen") { above.first?.rootViewController?.presentedViewController?.isBeingPresented == false }
        asked.open = false
        pause(0.1)
        asked.open = true
        wait("one sheet, the new one") { above.count == 1 && above[0].rootViewController?.presentedViewController?.isBeingPresented == false }
        XCTAssertTrue(asked.open)
        asked.open = false
        wait("nothing left") { above.isEmpty }
    }

    /// The model picker of a chat (postmortem/605): halfway, with a grabber,
    /// drawn from what the chat says now, one stage to each.
    func testHalfwayAndKeptUpToDate() throws {
        showChats()
        asked.open = true
        wait("on the screen") { above.first?.rootViewController?.presentedViewController?.isBeingPresented == false }
        XCTAssertEqual(above.count, 1)
        let sheet = try XCTUnwrap(above[0].rootViewController?.presentedViewController?.sheetPresentationController)
        XCTAssertEqual(sheet.detents.map(\.identifier), [.medium, .large])
        XCTAssertTrue(sheet.prefersGrabberVisible)
        XCTAssertEqual(Chat.shown, "first")
        asked.word = "second"
        wait("the open sheet follows the chat") { Chat.shown == "second" }
        asked.open = false
        wait("gone") { above.isEmpty }
    }

    func testAChatThatGoesTakesItsSheetAndIsLetGo() {
        showChats()
        asked.open = true
        wait("on the screen") { above.first?.rootViewController?.presentedViewController?.isBeingPresented == false }
        XCTAssertNotNil(Chat.last)
        asked.chat = false
        wait("its sheet goes too") { above.isEmpty }
        wait("nothing keeps the chat") { Chat.last == nil }
    }

    func testASheetOverItDoesNotCloseIt() {
        asked.open = true
        wait("on the screen") { above.first?.rootViewController?.presentedViewController?.isBeingPresented == false }
        asked.over = true
        wait("one over it") { above.first?.rootViewController?.presentedViewController?.presentedViewController?.isBeingPresented == false }
        asked.over = false
        wait("back on the page") { above.first?.rootViewController?.presentedViewController?.presentedViewController == nil }
        XCTAssertTrue(asked.open)
        XCTAssertEqual(above.count, 1)
        asked.open = false
        wait("gone") { above.isEmpty }
    }
}
