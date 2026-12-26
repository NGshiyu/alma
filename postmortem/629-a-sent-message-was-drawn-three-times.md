# 629: A sent message was drawn three times

2026-12-26 and 27 · Desktop, iOS, Android

## What happened

Sending a message to an agent looked rough. The bubble appeared, went, came
back as another one, and the chat above it jumped a few times on the way. With
an agent at work it was worse: the bubble vanished, a chip came up over the
composer, the chip vanished, and a new bubble was there in the transcript. For
a moment the same words could be on screen twice, or not at all.

## Cause

One message had three drawings, and nothing said they were the same message:

1. the bubble shown from the press of Send on, with an id of ours;
2. the agent's queue, with an id made from the queue file;
3. the transcript's row, with the id the agent gave it.

Each change took one drawing away and put another in, with its own entrance or
none. On top of that:

- The server says what came into the transcript first and what is still queued
  second, as two messages. Between them both had the words.
- The footer of the turn before ("Worked for 20s") was hidden while the agent
  worked, though the work was on the new message. It went and came back, and
  the chat jumped by its height twice.
- A chat read at its end was put at its new end from one frame to the next, so
  every change of height below was a jump of everything above.

## Fix

A message is one thing from the press on. The store remembers what each id was
shown as before (`ChatState.SentAs`), and the view keys its rows by that, so a
bubble that lands in the transcript stays the element it was.

- Bubble to queue and queue to transcript is one bubble that moves once and
  changes its look on the way (`hdc_sendmotion.go`).
- What the transcript has already is not drawn in the queue as well.
- A message sent while others wait stands last among them from the start. It
  comes in once they have made room for it.
- The turn before keeps its footer when the message was sent to a resting
  agent.
- A chat read at its end glides to its new end (`ScrollState.FollowTail`).

On the phones the same, and what only showed when each frame was looked at:

- The queue lets a message go before the transcript has it: Claude Code writes
  the one line before the other. The chip waits up to 0.6 s for its row instead
  of leaving an empty place.
- The composer's words fly to the bubble, the bubble to the chip and the chip
  to the row as one bubble drawn over the page (`BubbleHandover`, both phones).
  A place that waits for it is hidden in the same pass that puts the bubble
  there; hidden a pass later or earlier, there was one frame with both or none.
- What leaves gets its words by value. A queue on its way out went on reading
  the model, and its last chip took the next message's words.
- One change of height has one spring. On Android the page, the band over the
  composer and the queue each had their own, so the page went up and came down
  again; now all three read one `PageWay`. On iOS the queue is anchored at its
  foot (`FootAnchored`), since its top jumps when a chip goes.
- Reply chips and Ship belong to the turn before: they don't come back under a
  message on its way.
- The bar over the composer counts from the message on its way. The agent is at
  work before the transcript has it, and for that moment the bar showed the age
  of the message before (all three clients).
- iOS: the button that puts the keyboard away isn't drawn over the message just
  sent.
- With motion reduced the message stands in its new place at once. The queue
  still floated up, and a chip faded next to the row it had become.

Which message is which is told by the words, and only among what came after the
send. Words the agent changed (a paste, a path) go to the oldest one still on
its way, unless they are the words of a message that is queued.

## Checks

`TestE2EHdcSendMotion*` plays each case and reads every frame: sent to a
resting agent, queued and taken in, two queued with one or both taken, one that
joins others, two sent at once, one that fails. In each frame the message shows
exactly once and nothing jumps by more than the spring's fastest step.

Android: `SendMotionFramesTest` does the same on a device, once more with motion
reduced, and `SendMotionTest` checks the model. iOS: `SendMotionTests` checks
the model and the list, `HerdrSendMotionUITests` sends real messages against
`ALMA_DEV_HERDR_ECHO=queue`; its frames were read by eye.

## Not done

A message that couldn't be sent still leaves the phones' chat without a motion
of its own.

## Lesson

When the same thing is drawn by several parts of the view in turn, the joint is
where it looks broken, and each part's own test passes. Give it one identity
first, then animate; and test the whole way from the press to the end, frame by
frame. Things that move for the same reason read the same spring.
