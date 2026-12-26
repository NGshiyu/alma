package me.yetone.alma.agents

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
import me.yetone.alma.chat.RelayNote
import me.yetone.alma.design.GlassPaint
import me.yetone.alma.design.IosFont
import me.yetone.alma.design.LocalReduceMotion
import me.yetone.alma.design.SendFlight
import me.yetone.alma.design.SendFlightBubble
import me.yetone.alma.design.SendFlightOrigin
import me.yetone.alma.design.T
import me.yetone.alma.design.Theme
import me.yetone.alma.design.glassPaint
import me.yetone.alma.design.windowRect
import me.yetone.alma.markdown.LinkedText

/**
 * A message sent to an agent at work is drawn in two places, one after the
 * other: among the messages until the queue has it, over the composer while
 * it waits, and among the messages again once the agent takes it in. Each
 * used to fade or pop in as the other went, so one message was seen as three
 * (postmortem/629). Here it is one bubble that moves: at the moment the model
 * hands it on ([move]) the one that leaves is gone, the one it becomes is
 * there and hidden, and what is drawn is the bubble on its way between them
 * ([BubbleHandoverLayer], over the page), its look going over to the other's
 * as it goes. Down, the real one shows in the same frame.
 * (iOS: Agents/BubbleHandover.swift.)
 *
 * Both ends move while it does (the page glides to its end, the band over the
 * composer grows), so the end is asked for on every frame.
 */
@Stable
class BubbleHandover {
    enum class Place { Chat, Queue }

    /** One of the two places a message is drawn in. [key] is the message's
     *  own, the same in both. */
    data class Spot(val place: Place, val key: String)

    data class Move(val id: Int, val to: Spot, val text: String, val from: Look)

    var moves by mutableStateOf<List<Move>>(emptyList()); private set

    /** Chips whose message has moved on. They don't go out as well. */
    var left by mutableStateOf<Set<String>>(emptySet()); private set

    /** The page draws the moves, and may move things. Without it a hidden
     *  end would stay hidden. */
    internal var isShown = false
    internal var shape = Shape(1f)
    private var seq = 0
    private val marks = LinkedHashMap<Spot, MutableList<LayoutCoordinates>>()

    /** Where each move was drawn last. */
    private val drawn = HashMap<Int, Look>()

    /** The message at [from] is at [to] now. Called before either is drawn
     *  again, so the one that leaves is still on the page to be measured. */
    fun move(from: Spot, to: Spot, text: String, flight: SendFlight) {
        if (!isShown) return
        val words = words(text) ?: return
        if (!SendFlight.flies(words)) return
        val look = look(from, flight) ?: return
        if (flight.hides(from.key)) flight.land()
        seq += 1
        moves = moves.filter { it.to != from && it.to != to } + Move(seq, to, words, look)
        drawn.keys.retainAll(moves.mapTo(HashSet()) { it.id })
        drawn[seq] = look
        if (from.place == Place.Queue) left = left + from.key
        if (to.place == Place.Queue) left = left - to.key
    }

    fun hides(spot: Spot): Boolean = moves.any { it.to == spot }

    /** The bubble is down: the real one shows in the frame it goes. */
    fun land(id: Int) {
        if (moves.any { it.id == id }) moves = moves.filter { it.id != id }
        drawn.remove(id)
    }

    internal fun landAll() {
        moves = emptyList()
        left = emptySet()
        drawn.clear()
    }

    /** The queue no longer shows [key] at all. */
    internal fun forget(key: String) { if (key in left) left = left - key }

    // Where the two ends are

    internal fun mark(spot: Spot, at: LayoutCoordinates) {
        val here = marks[spot]
        if (here?.lastOrNull() === at) return
        // A list gives its rows' nodes to other messages as they scroll by.
        marks.values.forEach { it.remove(at) }
        marks.getOrPut(spot) { ArrayList(2) }.add(at)
        if (marks.size > 24) marks.values.removeAll { list -> list.none { it.isAttached } }
    }

    /** Where the bubble at [spot] is drawn now, in the window; null while it
     *  isn't. */
    internal fun frame(spot: Spot): Rect? =
        marks[spot]?.lastOrNull { it.isAttached }?.windowRect()?.takeIf { it.width > 1f }

    private fun look(spot: Spot, flight: SendFlight): Look? {
        lookGoing(spot)?.let { return it }
        // Its words are still on their way from the composer: on from there.
        if (flight.hides(spot.key)) flight.drawn?.let { return Look.of(it, spot.place, shape) }
        return frame(spot)?.let { Look.of(it, spot.place, shape) }
    }

    internal fun note(id: Int, look: Look) { if (drawn.containsKey(id)) drawn[id] = look }

    /** The bubble on its way to [spot], as last drawn. */
    internal fun lookGoing(spot: Spot): Look? = moves.firstOrNull { it.to == spot }?.let { drawn[it.id] ?: it.from }

    /** The two bubbles' measures, in pixels. */
    data class Shape(val density: Float, val chipType: Float = 15f / 17f, val bubbleRadius: Float = 20f * density) {
        val bubbleInset = Offset(14 * density, 10 * density)
        val chipInset = Offset(12 * density, 8 * density)
        val chipRadius = 16 * density
        fun inset(chip: Float) = Offset(mix(bubbleInset.x, chipInset.x, chip), mix(bubbleInset.y, chipInset.y, chip))
        fun inset(place: Place) = if (place == Place.Chat) bubbleInset else chipInset
        fun radius(chip: Float) = mix(bubbleRadius, chipRadius, chip)
    }

    /** The bubble as drawn in one instant. [box]: in the window. [chip]: 0 is
     *  a message's bubble, 1 a chip of the queue. [filled]: how much of its
     *  fill has come in, less than 1 while the words are still on their way
     *  from the composer. And how wide its words are set, as a bubble and as
     *  a chip. */
    data class Look(val box: Rect, val chip: Float, val filled: Float, val bubbleWords: Float, val chipWords: Float) {
        /** [p] of the way to the bubble at [end]. [toCome]: how far that one
         *  is still carried up by the page gliding to its end. It is aimed at
         *  where it is going, or the bubble would dip after it first. */
        fun going(end: Rect, place: Place, toCome: Float, p: Float, shape: Shape): Look {
            val x = mix(box.left, end.left, p)
            val y = mix(box.top, end.top - toCome * (1 - p), p)
            return Look(
                Rect(x, y, x + mix(box.width, end.width, p), y + mix(box.height, end.height, p)),
                chip = mix(chip, if (place == Place.Queue) 1f else 0f, p),
                filled = mix(filled, 1f, p),
                bubbleWords = if (place == Place.Chat) end.width - shape.bubbleInset.x * 2 else bubbleWords,
                chipWords = if (place == Place.Queue) end.width - shape.chipInset.x * 2 else chipWords,
            )
        }

        companion object {
            fun of(box: Rect, place: Place, shape: Shape, filled: Float = 1f): Look {
                val words = box.width - shape.inset(place).x * 2
                return if (place == Place.Chat) Look(box, 0f, filled, words, words * shape.chipType)
                else Look(box, 1f, filled, words / shape.chipType, words)
            }

            /** The words of a send on their way from the composer. Its padding
             *  comes in as it goes: here it is whole, round the words where
             *  they are. */
            fun of(flight: SendFlight.Drawn, place: Place, shape: Shape): Look {
                val inset = shape.inset(place) * (1 - flight.grown)
                val b = flight.box
                return of(Rect(b.left - inset.x, b.top - inset.y, b.right + inset.x, b.bottom + inset.y), place, shape, flight.filled)
            }
        }
    }

    companion object {
        /** The words a message is drawn as in both places; null for one that
         *  isn't the same bubble in both (a picture, a quote, a card's task). */
        fun words(text: String): String? {
            val said = AgentQueued.display(text)
            if (said.isEmpty() || HerdrMedia.imagePaths(said).isNotEmpty() || BoardContext.split(said).second != null) return null
            if (RelayNote.of(said) != null || HerdrQuote.splitAll(said) != null) return null
            return said
        }

        /** However the page fares, nothing stays hidden longer than this. */
        const val CAP_MS = 800L
    }
}

private fun mix(a: Float, b: Float, p: Float) = a + (b - a) * p

/** The chat's moves, for the rows and chips that can be an end of one. */
val LocalBubbleHandover = staticCompositionLocalOf<BubbleHandover?> { null }

/** The key of the chat's row a message is in (AgentRow.key). */
val LocalAgentRowKey = staticCompositionLocalOf<String?> { null }

/** How far a move is, a frame at a time. */
class BubbleHandoverClock {
    private var last = Long.MIN_VALUE
    private var waited = 0.0
    private var gone = 0.0
    private var started = false

    /** [alpha]: below 1 there is nothing to go to, and it goes out where it is. */
    data class Time(val p: Float = 0f, val alpha: Float = 1f) {
        val landed: Boolean get() = p >= 1f || alpha <= 0f
    }

    /** [found]: the bubble it goes to is on the page. */
    fun tick(nanos: Long, found: Boolean): Time {
        val dt = if (last == Long.MIN_VALUE) 0.0 else ((nanos - last) / 1e9).coerceIn(0.0, 0.05)
        last = nanos
        if (started || found) {
            if (started) gone += dt
            started = true
            // From rest and back to it, and never past its end.
            val w = 2 * PI / RESPONSE * gone
            val p = (1 - (1 + w) * exp(-w)).toFloat()
            return Time(p = if (p > 0.995f) 1f else p)
        }
        waited += dt
        if (waited <= PATIENCE) return Time()
        return Time(alpha = (1 - (waited - PATIENCE) / FADE).toFloat().coerceAtLeast(0f))
    }

    companion object {
        /** A row takes a frame or two to be on the page. Longer than this and
         *  it isn't going to be: the reader is somewhere else in the
         *  conversation. */
        const val PATIENCE = 0.1
        const val FADE = 0.12
        const val RESPONSE = 0.3
    }
}

/** One of the places a sent message is drawn in: hidden while its bubble is
 *  on its way here. [leaves]: one may set out from here too. Before the
 *  bubble's own background and padding, so it measures the whole of it. */
fun Modifier.bubbleSpot(place: BubbleHandover.Place, key: String, leaves: Boolean): Modifier = composed {
    val handover = LocalBubbleHandover.current ?: return@composed this
    val spot = remember(place, key) { BubbleHandover.Spot(place, key) }
    // Asked while composing, not while drawing: it goes in the frame the
    // bubble on its way comes in, which is one that composes. Drawn anew
    // before that, there was neither for a frame.
    val hidden by remember(handover, spot) {
        derivedStateOf { handover.hides(spot) || place == BubbleHandover.Place.Queue && key in handover.left }
    }
    val shown = if (hidden) 0f else 1f
    this
        .graphicsLayer { alpha = shown }
        .onGloballyPositioned { if (leaves || handover.hides(spot)) handover.mark(spot, it) }
}

/** The words of a send to an agent that is at work, with others waiting
 *  already: they go up into the queue. */
@Composable
internal fun queuedFlightBubble(): SendFlightBubble =
    SendFlightBubble(12.dp, 8.dp, 16.dp, Theme.Bubble.user, IosFont.subheadline, glassPaint())

/** Draws the bubbles on their way. Over the whole page, composer included.
 *  [toCome]: how far the page still glides to its end. */
@Composable
fun BubbleHandoverLayer(handover: BubbleHandover, toCome: () -> Float, modifier: Modifier = Modifier) {
    val still = LocalReduceMotion.current
    val density = LocalDensity.current
    val type = IosFont.subheadline.fontSize.value / IosFont.message.fontSize.value
    val radius = with(density) { Theme.Radius.bubble.toPx() }
    val shape = remember(density, type, radius) { BubbleHandover.Shape(density.density, type, radius) }
    DisposableEffect(handover, still) {
        handover.isShown = !still
        onDispose {
            handover.isShown = false
            handover.landAll()
        }
    }
    handover.shape = shape
    val origin = remember { SendFlightOrigin() }
    val glass = glassPaint()
    Box(
        modifier.fillMaxSize().clearAndSetSemantics {}
            .onGloballyPositioned { origin.rect = it.windowRect() },
    ) {
        handover.moves.forEach { move -> key(move.id) { MovingBubble(handover, move, shape, glass, origin, toCome) } }
    }
}

@Composable
private fun MovingBubble(
    handover: BubbleHandover, move: BubbleHandover.Move, shape: BubbleHandover.Shape, glass: GlassPaint,
    origin: SendFlightOrigin, toCome: () -> Float,
) {
    var time by remember { mutableStateOf(BubbleHandoverClock.Time()) }
    // Where the end was last seen: held to if its row is gone.
    val end = remember { arrayOfNulls<Rect>(1) }
    fun end(): Rect? = (handover.frame(move.to) ?: end[0]).also { end[0] = it }
    // The width the words are set at, anew only as the end is found (or as it
    // changes): a frame of the way sets nothing.
    var words by remember { mutableStateOf(move.from.bubbleWords.roundToInt() to move.from.chipWords.roundToInt()) }
    LaunchedEffect(Unit) {
        val clock = BubbleHandoverClock()
        while (!time.landed) withFrameNanos { now ->
            val at = end()
            if (at != null) {
                val w = (at.width - shape.inset(move.to.place).x * 2).roundToInt()
                words = if (move.to.place == BubbleHandover.Place.Chat) words.copy(first = w) else words.copy(second = w)
            }
            time = clock.tick(now, at != null)
            // In the frame's own turn: the real one shows in the same frame.
            if (time.landed) handover.land(move.id)
        }
    }
    LaunchedEffect(Unit) {
        delay(BubbleHandover.CAP_MS)
        handover.land(move.id)
    }
    // How much of a chip it is: the end is known by the way it goes.
    fun chip(): Float = mix(move.from.chip, if (move.to.place == BubbleHandover.Place.Queue) 1f else 0f, time.p)
    val fill = Theme.Bubble.user
    val pill = remember { Path() }
    Box(
        Modifier.fillMaxSize()
            .graphicsLayer { alpha = time.alpha }
            // Asked for as it is drawn, after the page was laid out: the end
            // is where it is in this frame.
            .drawWithContent {
                val p = time.p
                val look = end()?.let { move.from.going(it, move.to.place, if (move.to.place == BubbleHandover.Place.Chat) toCome() else 0f, p, shape) } ?: move.from
                handover.note(move.id, look)
                val at = origin.rect.topLeft
                val inset = shape.inset(look.chip)
                val size = Size(look.box.width, look.box.height)
                val round = CornerRadius(shape.radius(look.chip))
                translate(look.box.left - at.x, look.box.top - at.y) {
                    with(glass) { draw(size, round, look.chip * look.filled) }
                    drawRoundRect(fill, size = size, cornerRadius = round, alpha = (1 - look.chip) * look.filled)
                    pill.rewind()
                    pill.addRoundRect(RoundRect(0f, 0f, size.width, size.height, round))
                    clipPath(pill) { translate(inset.x, inset.y) { this@drawWithContent.drawContent() } }
                }
            },
    ) {
        // Set as the bubble has them and as the chip does, one over the other
        // and drawn at the same size, so the letters stay put while one goes
        // over into the other. Each gives way late: with both at a half, the
        // words went pale on the way.
        LinkedText(
            move.text, IosFont.message, Theme.Bubble.userText,
            Modifier.graphicsLayer {
                val t = chip()
                alpha = 1 - t * t
                scaleX = 1 + (shape.chipType - 1) * t
                scaleY = scaleX
                transformOrigin = TransformOrigin(0f, 0f)
            }.setAt { words.first },
        )
        T(
            move.text, IosFont.subheadline, Theme.Text.secondary,
            Modifier.graphicsLayer {
                val t = 1 - chip()
                alpha = 1 - t * t
                scaleX = 1 + (1 / shape.chipType - 1) * t
                scaleY = scaleX
                transformOrigin = TransformOrigin(0f, 0f)
            }.setAt { words.second },
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Words set in [width] pixels, and a pixel over: their own width, rounded,
 *  can be a hair short of the line. */
private fun Modifier.setAt(width: () -> Int): Modifier = layout { measurable, _ ->
    val placeable = measurable.measure(Constraints(maxWidth = maxOf(1, width() + 1)))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}
