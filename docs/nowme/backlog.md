# NowMe backlog

Change requests from Giacomo, in his words where useful. Not yet scheduled unless noted.
From 2026-12-19 on, this work is meant for the local agents (Qwen on gz-llm), not cloud agents.
Global search phase 1 runs separately (branch `nowme/search`, spec in `docs/nowme/search.md`).

## Requested 2026-12-19

1. **Dark theme follows the system on Linux.** DONE (main 5d2c3b8e).
2. **Reactions like Beeper.** Reactions must not go through the composer + Send.
   Desktop: hovering a message shows a bar with 6 frequent emoji plus "+" for the full picker; one click sends the
   reaction immediately. Phone: long-press shows the same bar. Estimate 1-2 days.
3. **"Archived" folder.** All archived Telegram chats (later: every network) go into an "Archived" folder,
   out of the main list.
   - Bridge: create portals for all chats (raise `create_limit`), archived chats tagged on creation
     (`only_bridge_tags` already includes `m.lowpriority`).
   - Client: show low-priority/archived rooms in their own folder instead of burying them at the bottom;
     archive/unarchive from the chat menu. Estimate 1-2 days.
4. **Voice messages.** Record, preview, send, on desktop and phone (priority 2 after search). Estimate 4-6 days.
5. **New app icon** replacing the SchildiChat one. Invent one that plays on the name:
   "Now" = time/calendar (the app will also help plan time), "Me" = the social network of contacts,
   and the AI assistant called **Naomi** (NowMe / Naomi). Propose a few options to Giacomo before committing.
6. **Single title bar.** Today the current view is repeated (e.g. "Favorites" in the window title, again on a
   row below, and as the selected tab). Merge everything into ONE row, in this order:
   1. search
   2. new chat (not only Matrix: other networks in the future)
   3. functional filter: important / normal / archived
   4. network filter: all, Matrix, Telegram for now, then every other bridge
   5. options
