import SwiftUI

/// A message sent to an agent at work is drawn in two places, one after the
/// other: among the messages until the queue has it, over the composer while
/// it waits, and among the messages again once the agent takes it in. Each
/// used to fade or pop in as the other went, so one message was seen as
/// three (postmortem/629). Here it is one bubble that moves: at the moment
/// the model hands it on (`move`) the one that leaves is gone, the one it
/// becomes is there and hidden, and what is drawn is the bubble on its way
/// between them (`BubbleHandoverLayer`, over the page), its look going over
/// to the other's as it goes. Down, the real one shows in the same frame.
///
/// Both ends move while it does (the page glides to its end, the band over
/// the composer grows), so the end is asked for on every frame, as
/// `SendFlight` asks for its own.
@MainActor
@Observable
final class BubbleHandover {
    enum Place: Hashable { case chat, queue }

    /// One of the two places a message is drawn in. `key` is the message's
    /// own, the same in both.
    struct Spot: Hashable {
        let place: Place
        let key: String
    }

    /// The bubble as drawn in one instant.
    struct Look: Equatable {
        /// In the window.
        var box: CGRect
        /// 0: a message's bubble. 1: a chip of the queue.
        var chip: CGFloat
        /// How much of its fill has come in: less than 1 while the words are
        /// still on their way from the composer.
        var filled: CGFloat = 1
        /// How wide its words are set, as a bubble and as a chip.
        var bubbleWords: CGFloat
        var chipWords: CGFloat
    }

    struct Move: Identifiable, Equatable {
        let id: Int
        let to: Spot
        let text: String
        let from: Look
    }

    private(set) var moves: [Move] = []
    /// Chips whose message has moved on. They don't go out as well.
    private(set) var left: Set<String> = []
    /// The page draws the moves. Without it a hidden end would stay hidden.
    @ObservationIgnored var isShown = false
    @ObservationIgnored private var seq = 0
    @ObservationIgnored private var marks: [Spot: [Mark]] = [:]
    /// Where each move was drawn last.
    @ObservationIgnored private var drawn: [Int: Look] = [:]

    private struct Mark { weak var view: UIView? }

    nonisolated init() {}

    /// The words a message is drawn as in both places; nil for one that isn't
    /// the same bubble in both (a picture, a quote, a card's task).
    nonisolated static func words(_ text: String) -> String? {
        let said = AgentQueuedStack.display(text)
        guard !said.isEmpty, HerdrMedia.imagePaths(in: said).isEmpty, BoardContext.split(said).1 == nil,
              RelayNote.of(said) == nil, HerdrQuote.splitAll(said) == nil else { return nil }
        return said
    }

    /// The message at `from` is at `to` now. Called before either is drawn
    /// again, so the one that leaves is still on the page to be measured.
    func move(from: Spot, to: Spot, text: String, flight: SendFlight) {
        guard isShown, let words = Self.words(text), SendFlight.flies(words), let look = look(at: from, flight: flight) else { return }
        if flight.hides(from.key) { flight.land() }
        seq &+= 1
        let id = seq
        marks[to] = nil
        moves.removeAll { $0.to == from || $0.to == to }
        moves.append(Move(id: id, to: to, text: words, from: look))
        drawn = [id: look].merging(drawn.filter { d in moves.contains { $0.id == d.key } }) { a, _ in a }
        if from.place == .queue { left.insert(from.key) }
        if to.place == .queue { left.remove(to.key) }
        Task { @MainActor [weak self] in
            // Whatever became of the page, nothing stays hidden.
            try? await Task.sleep(for: .milliseconds(800))
            self?.land(id)
            if from.place == .queue { self?.left.remove(from.key) }
        }
    }

    func hides(_ spot: Spot) -> Bool { moves.contains { $0.to == spot } }

    /// The bubble is down: the real one shows in the frame it goes.
    func land(_ id: Int) {
        guard moves.contains(where: { $0.id == id }) else { return }
        var t = Transaction()
        t.disablesAnimations = true
        withTransaction(t) { moves.removeAll { $0.id == id } }
        drawn[id] = nil
    }

    func landAll() { for move in moves { land(move.id) } }

    // MARK: Where the two ends are

    func mark(_ spot: Spot, _ view: UIView) {
        var here = marks[spot, default: []].filter { $0.view != nil }
        guard !here.contains(where: { $0.view === view }) else { return }
        here.append(Mark(view: view))
        marks[spot] = here
        if marks.count > 24 { marks = marks.filter { $0.value.contains { $0.view != nil } } }
    }

    /// Where the bubble at `spot` is drawn now; nil while it isn't.
    func frame(of spot: Spot) -> CGRect? {
        for mark in marks[spot, default: []].reversed() {
            if let view = mark.view, view.isOnPage, let frame = view.drawnFrame { return frame }
        }
        return nil
    }

    private func look(at spot: Spot, flight: SendFlight) -> Look? {
        if let move = moves.first(where: { $0.to == spot }) { return drawn[move.id] ?? move.from }
        // Its words are still on their way from the composer: on from there.
        if flight.hides(spot.key), let drawn = flight.drawn { return Look(drawn, place: spot.place) }
        guard let box = frame(of: spot) else { return nil }
        return Look(box: box, place: spot.place)
    }

    func note(_ id: Int, _ look: Look) { drawn[id] = look }
}

extension BubbleHandover.Look {
    static let bubbleInset = CGSize(width: 14, height: 10)
    static let chipInset = CGSize(width: 12, height: 8)
    static let chipRadius: CGFloat = 16

    /// The chip's type against the bubble's.
    @MainActor static var chipType: CGFloat {
        UIFont.preferredFont(forTextStyle: .subheadline).pointSize / UIFont.preferredFont(forTextStyle: .body).pointSize
    }

    @MainActor
    init(box: CGRect, place: BubbleHandover.Place) {
        self.box = box
        switch place {
        case .chat:
            chip = 0
            bubbleWords = box.width - Self.bubbleInset.width * 2
            chipWords = bubbleWords * Self.chipType
        case .queue:
            chip = 1
            chipWords = box.width - Self.chipInset.width * 2
            bubbleWords = chipWords / Self.chipType
        }
    }

    /// The words of a send on their way from the composer. Its padding comes
    /// in as it goes: here it is whole, round the words where they are.
    @MainActor
    init(_ drawn: SendFlight.Drawn, place: BubbleHandover.Place) {
        let inset = place == .chat ? Self.bubbleInset : Self.chipInset
        self.init(box: drawn.box.insetBy(dx: -inset.width * (1 - drawn.grown), dy: -inset.height * (1 - drawn.grown)), place: place)
        filled = drawn.filled
    }

    /// `p` of the way to the bubble at `end`. `toCome`: how far that one is
    /// still carried up by the page gliding to its end. It is aimed at where
    /// it is going, or the bubble would dip after it first.
    func going(to end: CGRect, in place: BubbleHandover.Place, toCome: CGFloat = 0, _ p: CGFloat) -> Self {
        func mix(_ a: CGFloat, _ b: CGFloat) -> CGFloat { a + (b - a) * p }
        let y = end.minY - toCome * (1 - p)
        var out = self
        out.box = CGRect(x: mix(box.minX, end.minX), y: mix(box.minY, y), width: mix(box.width, end.width), height: mix(box.height, end.height))
        out.chip = mix(chip, place == .queue ? 1 : 0)
        out.filled = mix(filled, 1)
        switch place {
        case .chat: out.bubbleWords = end.width - Self.bubbleInset.width * 2
        case .queue: out.chipWords = end.width - Self.chipInset.width * 2
        }
        return out
    }
}

extension SendFlightBubble {
    /// The words of a send to an agent: into the chat, or among those that
    /// wait in its queue.
    static var sent: Self {
        .init(inset: BubbleHandover.Look.bubbleInset, radius: Theme.Radius.bubble, fill: Theme.Bubble.user)
    }

    @MainActor static var queued: Self {
        var bubble = Self(inset: BubbleHandover.Look.chipInset, radius: BubbleHandover.Look.chipRadius, fill: .clear,
                          type: (UIFont.preferredFont(forTextStyle: .subheadline).pointSize, 0))
        bubble.glass = true
        return bubble
    }
}

extension EnvironmentValues {
    /// The id of the chat's row a message is in (AgentRowPayload.id).
    @Entry var agentRowID: String?
}

/// How far a move is, a frame at a time.
final class BubbleHandoverClock {
    private var last: TimeInterval?
    private var waited: TimeInterval = 0
    private var gone: TimeInterval = 0
    private var started = false

    /// A row takes a frame or two to be on the page. Longer than this and it
    /// isn't going to be: the reader is somewhere else in the conversation.
    static let patience: TimeInterval = 0.1
    static let fade: TimeInterval = 0.12
    static let response = 0.3

    struct Time: Equatable {
        var p: CGFloat = 0
        /// Nothing to go to: it goes out where it is.
        var alpha: Double = 1
        var landed: Bool { p >= 1 || alpha <= 0 }
    }

    /// `found`: the bubble it goes to is on the page.
    func tick(_ now: TimeInterval, found: Bool) -> Time {
        let dt = last.map { min(max(now - $0, 0), 0.05) } ?? 0
        last = now
        if started || found {
            if started { gone += dt }
            started = true
            // From rest and back to it, and never past its end.
            let p = SendFlightClock.spring(gone, response: Self.response)
            return Time(p: p > 0.995 ? 1 : p)
        }
        waited += dt
        guard waited > Self.patience else { return Time() }
        return Time(alpha: max(0, 1 - (waited - Self.patience) / Self.fade))
    }
}

extension View {
    /// One of the places a sent message is drawn in: hidden while its bubble
    /// is on its way here. `leaves`: one may set out from here too.
    func bubbleSpot(_ place: BubbleHandover.Place, _ key: String, leaves: Bool) -> some View {
        modifier(BubbleSpot(spot: .init(place: place, key: key), leaves: leaves))
    }
}

private struct BubbleSpot: ViewModifier {
    let spot: BubbleHandover.Spot
    let leaves: Bool
    @Environment(BubbleHandover.self) private var handover: BubbleHandover?

    func body(content: Content) -> some View {
        let coming = handover?.hides(spot) == true
        let hidden = coming || spot.place == .queue && handover?.left.contains(spot.key) == true
        content
            .opacity(hidden ? 0 : 1)
            .animation(nil, value: hidden)
            .background {
                if leaves || coming { SendFlightMark { handover?.mark(spot, $0) } }
            }
    }
}

/// Draws the bubbles on their way. Over the whole page, composer included.
struct BubbleHandoverLayer: View {
    let handover: BubbleHandover
    /// How far the page still glides to its end.
    let toCome: () -> CGFloat
    @State private var origin = SendFlightOrigin()

    var body: some View {
        ZStack(alignment: .topLeading) {
            SendFlightMark { [origin] in origin.mark = $0 }
            ForEach(handover.moves) { move in
                MovingBubble(handover: handover, move: move, layer: origin, toCome: toCome)
            }
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
        .onAppear { handover.isShown = true }
        .onDisappear {
            handover.isShown = false
            handover.landAll()
        }
    }
}

private struct MovingBubble: View {
    let handover: BubbleHandover
    let move: BubbleHandover.Move
    let layer: SendFlightOrigin
    let toCome: () -> CGFloat
    @State private var clock = BubbleHandoverClock()
    @State private var end = End()

    /// Where the end was last seen: held to if its row is gone.
    private final class End { var box: CGRect? }

    var body: some View {
        TimelineView(.animation) { context in
            let _ = { if let box = handover.frame(of: move.to) { end.box = box } }()
            let time = clock.tick(context.date.timeIntervalSinceReferenceDate, found: end.box != nil)
            let look = end.box.map { move.from.going(to: $0, in: move.to.place, toCome: move.to.place == .chat ? toCome() : 0, time.p) } ?? move.from
            let _ = handover.note(move.id, look)
            let origin = layer.drawn?.origin ?? .zero
            BubbleHandoverFrame(text: move.text, look: look)
                .opacity(time.alpha)
                .offset(x: look.box.minX - origin.x, y: look.box.minY - origin.y)
                .onChange(of: time.landed) { _, landed in
                    if landed { handover.land(move.id) }
                }
        }
    }
}

/// The bubble part of the way between a message's and a chip's.
struct BubbleHandoverFrame: View {
    let text: String
    let look: BubbleHandover.Look

    var body: some View {
        let t = look.chip
        let small = BubbleHandover.Look.chipType
        let from = BubbleHandover.Look.bubbleInset, to = BubbleHandover.Look.chipInset
        let inset = CGSize(width: from.width + (to.width - from.width) * t, height: from.height + (to.height - from.height) * t)
        let pill = RoundedRectangle(cornerRadius: Theme.Radius.bubble + (BubbleHandover.Look.chipRadius - Theme.Radius.bubble) * t, style: .continuous)
        ZStack(alignment: .topLeading) {
            // Set as the bubble has them and as the chip does, one over the
            // other and drawn at the same size, so the letters stay put
            // while one goes over into the other. Each gives way late: with
            // both at a half, the words went pale on the way.
            LinkedText(text: text)
                .font(.message)
                .foregroundStyle(Theme.Bubble.userText)
                .tint(Theme.Bubble.userText)
                .frame(width: max(1, look.bubbleWords + 0.5), alignment: .leading)
                .fixedSize(horizontal: false, vertical: true)
                .scaleEffect(1 + (small - 1) * t, anchor: .topLeading)
                .opacity(1 - t * t)
            Text(text)
                .font(.subheadline)
                .foregroundStyle(Theme.Text.secondary)
                .lineLimit(3)
                .frame(width: max(1, look.chipWords + 0.5), alignment: .leading)
                .fixedSize(horizontal: false, vertical: true)
                .scaleEffect(1 + (1 / small - 1) * (1 - t), anchor: .topLeading)
                .opacity(1 - (1 - t) * (1 - t))
        }
        .offset(x: inset.width, y: inset.height)
        .frame(width: max(1, look.box.width), height: max(1, look.box.height), alignment: .topLeading)
        .clipShape(pill)
        .background {
            ZStack {
                Color.clear.floatingChrome(pill, interactive: false).opacity(t * look.filled)
                pill.fill(Theme.Bubble.user).opacity((1 - t) * look.filled)
            }
        }
    }
}
