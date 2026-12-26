// Which bots and rooms stand in the strip of faces over the chat list
// (FaceStrip), as on the desktop's sidebar
// (desktop-native/internal/app/bots_chat.go sbBotsGroups).

import Foundation

enum BotsSidebar {
    /// The bots listed: the enabled ones, Alma (the main one) first; none
    /// of her when her own face already leads the strip.
    static func shownBots(_ bots: [BotProfile], hidingAlma: Bool = false) -> [BotProfile] {
        let on = bots.filter(\.enabled)
        return (hidingAlma ? [] : on.filter(\.isDefault)) + on.filter { !$0.isDefault }
    }

    /// Chats the chat list leaves to the faces above it, so none is there
    /// twice: every room's, and each listed bot's 1:1 chat (Alma's is her
    /// conversation, which has a row of its own). A search finds them all.
    static func cardThreadIds(bots: [BotProfile], rooms: [BotRoom]) -> Set<String> {
        Set(rooms.map(\.threadId)).union(shownBots(bots).filter { !$0.isDefault }.compactMap(\.dmThreadId))
    }

    /// They show once the Mac answers for bots and has one on.
    static func shows(supported: Bool, loaded: Bool, bots: [BotProfile]) -> Bool {
        supported && loaded && !shownBots(bots).isEmpty
    }
}

/// The New Room sheet, from the strip's + (no bot) or a bot's "New Room
/// with @slug".
struct NewRoomRequest: Identifiable {
    let id = UUID()
    let botId: String?
}
