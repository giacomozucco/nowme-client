# NowMe global search: UX spec and implementation plan

Status: **approved 2026-12-19** (decisions in section 0); **phase 1 implemented** (Day 1 + SDK
patch, see section 8). Branch: `nowme/search`. SDK patch: branch `nowme/search` of
[giacomozucco/nowme-matrix-rust-sdk](https://github.com/giacomozucco/nowme-matrix-rust-sdk).

Goal: Beeper-like global search across all chats (mostly bridged Telegram / WhatsApp /
Signal rooms on our own Synapse, plus some native, possibly encrypted, Matrix rooms), on
Android (touch) and Linux desktop (keyboard-first), with excellent UX, in 4-6 days of work.

---

## 0. Decisions (Giacomo, 2026-12-19)

These override anything below that says otherwise.

1. **SDK patch: yes**, on our own public fork of the Rust SDK
   (`giacomozucco/nowme-matrix-rust-sdk`, Apache-2.0 like upstream): prefix matching, accent
   folding, exact room-set restriction, backfill progress and configurable depth (section 3.7,
   items 1-4).
2. **Server search** (Synapse `/search`) **on by default** for unencrypted, bridged rooms. The
   Synapse DB is PostgreSQL 17.
3. **Local history depth:** desktop **12 months**; phone **3 months**, backfill **on Wi-Fi only**
   (and only with the app in the foreground).
4. The **inbox search box becomes global search**.
5. **Changed from the proposal:** the search box is **always visible on desktop too**, like on
   the phone (not only behind Ctrl+K). The shortcuts stay as focus shortcuts: **Ctrl+K** in the
   inbox, **Ctrl+Shift+F** from anywhere.
6. Search covers **all logged-in accounts** together.
7. **Recent searches** stored on the device only, **on by default**.
8. **Newest first**; relevance sort later.

Implementation choices that follow from them:

- Prefix matching applies to **every** word of the query, not only the last one (one line in the
  query parser; `rist piaz` finds "ristorante in piazza"). Phrases stay exact. This replaces the
  "send the last word after a pause" workaround of 2.7.
- Desktop backfill sweeps 4 weeks at a time (13 sweeps for 52 weeks) instead of week by week, so
  a deep backfill over ~1,000 rooms does not need 52 passes with the 1 s foreground pacing.

---

## 1. What exists today (findings)

### 1.1 Revenge search today

- `compose/search/SearchProvider.kt` is a 3-method interface (`onSearchType`, `onSearchEnter`,
  `onSearchCleared`). Each destination's view model implements it and is published via
  `LocalSearchProvider`.
- `KeyboardActionHandler` owns the query as a `KeyboardActionMode.Search` (query, provider,
  focus container, `navigating`). `searchQueryForDestination(provider)` exposes the query to
  the matching destination only. `Action.Global.Search` (default **Ctrl+K**,
  `keybindings-default.toml`) opens the search bar of the focused destination; Enter moves
  focus into the results (`focusSearchResults`). Up/Down for search history are TODOs.
- `SearchBar.kt` is a plain `TextField`; on touch it appears from the magnifier icon in
  `TopNavigationSearchOrTitle`.
- **Inbox** (`InboxViewModel.filteredRooms`): case-insensitive substring match on room name /
  private room name, sorted by match position. Spaces are ignored while searching.
- **Conversation** (`ConversationViewModel.timelineItemsState`): filters the *already loaded*
  timeline items in memory with `EventContent.matchesSearch`, inserting day dividers. Nothing
  beyond what is paginated in is found.
- Jumping to an event is already solved: `Destination.Conversation(timelineParams =
  CreateTimelineParams.Focused(eventId))` opens a focused timeline (server `/context` if
  needed) and `ConversationScreen` highlights the jump target.
- Bridge info is already mapped: `RoomInfo.bridgeState.protocol` (`id`, `displayName`,
  `avatarUrl`), used by `InboxRow` for the network badge.
- No unit tests exist in the app modules; `composeApp` already has `commonTest` with
  `kotlin.test`, so a `desktopTest` source set works without build changes.

### 1.2 Imported Element X matrix layer

- `MessageSearchService.createMessageSearch(scope, roomId?)` -> `MessageSearch`
  (`setQuery`, `paginate`, `results: StateFlow`, `paginationState`). Implemented by
  `RustMessageSearch` over the FFI `Client.searchService()`.
- `roomId` scoping is a **client-side filter** on top of the global stream (documented in the
  interface): a small room may need many `paginate()` calls before anything shows.
- `RustMessageSearch.setQuery` escapes the query (`TantivyQueryEscaper`): every word becomes a
  required term (`+word`), so the semantics are AND, and all operators are disabled.
- `FeatureFlags.MessageSearch` defaults to **false**, and `DefaultFeatureFlagService` just
  returns the default. So today no index is built. `RustMatrixClientFactory` wires the index
  (`withSearchIndexStore`, directory `<session files>/search-index`, encrypted at rest with
  the client secret) only when the flag is on, and **deletes** the index directory when the
  flag is off.
- `RustSearchBackfillService` exists but is commented out in `RustMatrixClient` (it depends on
  Android WorkManager). The FFI `Client.runSearchBackfill(strategy)` is available directly.
- The FFI SDK is built with `experimental-search` (default feature of `matrix-sdk-ffi`).

### 1.3 The Rust SDK search index (matrix-rust-sdk at ad832ab, tantivy 0.27)

| Question | Answer |
|---|---|
| Engine | tantivy, **one index per room**, on disk (encrypted) under `search-index/`. |
| What is indexed | `m.room.message` text/emote/notice/server-notice/location; image/video/audio/file as *filename + caption*; stickers; polls (question + answers). Edits replace the original (keyed by original event id, latest edit wins); redactions remove. Not indexed: room names/topics, state events, voice notes have only their filename. |
| Schema | `event_id` (stored), `original_event_id`, `body` (TEXT, default tokenizer), `date` (indexed + fast, second precision), `sender` (STRING, exact). No room id, no msgtype field. |
| Tokenizer | tantivy `default`: split on non-alphanumerics, lowercase, drop tokens > 40 chars. **No stemming, no accent folding** (`perche` does not match `perché`), no CJK segmentation. |
| Query syntax | tantivy QueryParser over `body`. Supports `+must`, `-not`, `AND/OR`, `"phrases"`, phrase-prefix `"two wor"*`, and **explicit fields**: `sender:"@x:y"`, `date:[2026-01-01T00:00:00Z TO 2026-02-01T00:00:00Z]`. **No single-word prefix** (`wor*` is not valid; phrase-prefix needs at least two words, checked in tantivy source) and no fuzzy (not configured). |
| Ranking | **Newest first only** (`order_by_fast_field(date, Desc)`), no relevance scoring exposed. |
| Global scope | `Client::search_messages(query)` opens every joined room's index, primes a 100-result cursor per room and k-way merges by timestamp. Pages of 20, events resolved (store or `/event`) 10 at a time. Core supports `only_dm_rooms()` / `no_dms()`, but **the FFI `SearchService` exposes neither, nor a room list**: room/network scoping must be client-side. Per-room `Room::search_messages` exists in Rust but is not exported over FFI. |
| Result shape | `SearchServiceResult.Message { roomId, eventId, sender, senderProfile, content (TimelineItemContent), timestamp }`, delivered as `VectorDiff` updates. **No snippets, no highlight offsets, no total count** over FFI (core has `total_count` per room). |
| Pagination | `paginate()` pulls the next page of 20; `Idle{endReached}` / `Loading`. One query at a time per `SearchService`. |
| Encrypted rooms | **Yes.** Events are indexed from the event cache after decryption; late-decrypted UTDs are indexed by the redecryptor. The index itself is encrypted at rest. |
| "Only messages received while enabled" | Every event cache update (sync *and* back-pagination) is indexed. On the first backfill run, `reindex_stored_events` indexes everything already in the event cache store once (`reindexed-v1` marker). What is never in the event cache is never indexed. |

### 1.4 Backfill

- **Yes, it can be backfilled, and the SDK already does it.** `Client.runSearchBackfill(
  FOREGROUND|BACKGROUND)` (FFI, returns a `TaskHandle`) sweeps all joined rooms,
  most-recently-active first, back-paginating week by week down to **13 weeks (~3 months,
  hard-coded `MAX_BACKFILL_WEEKS`)**, at the lowest priority of the shared back-pagination
  queue (3 concurrent by default), max 10 network batches per room per week. Foreground mode
  adds 1 s between rooms. Paginated events flow into the event cache and therefore into the
  index.
- It **requires automatic back-pagination** (`ClientBuilder.enableAutomaticBackPagination`),
  which in Revenge is the user pref `ScPrefs.AUTOMATIC_BACK_PAGINATION`, default **false**,
  read at client creation.
- **No progress API**: only `isFinished()` on the handle. A "40%" display needs either our own
  estimate or a small SDK patch.
- Any ordinary back-pagination (user scrolling a chat, a Kotlin loop on
  `Timeline.paginateBackwards`) also feeds the index, so "index this whole chat" for one
  room is possible from Kotlin without SDK changes.

### 1.5 Server-side search (Synapse `/search`)

- **Not available in the SDK or FFI** (no wrapper, and no generic raw-request method on the
  FFI `Client`). It has to be raw HTTP: `POST {homeserver}/_matrix/client/v3/search` with the
  session access token (`Client.session().accessToken`, `Client.homeserver()`), via Ktor
  (`ktor-client-core` is already a `composeApp` dependency). Token refresh is the SDK's job;
  on 401 we re-read the session and retry once.
- Synapse on PostgreSQL: full-text over `content.body` (and room name/topic), English
  text-search config, websearch-style syntax (quotes, `OR`, `-`), prefix matching on terms
  (to confirm on our Synapse version). `order_by: recent | rank`, `next_batch` pagination,
  `count`, `highlights`, optional `event_context`.
- Filters available server-side (`RoomEventFilter`): `rooms`, `not_rooms`, `senders`,
  `not_senders`, `types`, `contains_url`. **No date range** (post-filter; with
  `order_by=recent` we can stop paging once past the lower bound).
- Covers **all history the server has**, including what the bridges backfilled, with zero
  client-side indexing. Cannot see encrypted rooms.
- Hybrid idea: local index for speed, offline use and encrypted rooms, server for deep
  history of unencrypted (bridged) rooms. Merge both newest-first and dedupe by `eventId`.

### 1.6 Element X reference (features/home/impl/.../search)

`GlobalSearchPresenter`: one query field, a ROOMS / MESSAGES target toggle, 200 ms debounce,
room list search + `MessageSearch` in parallel, pagination when the visible range is within
10 items of the end, search history (queries + rooms opened) in a file store, media results
with thumbnails, and `startSearchBackfill(FOREGROUND)` when the search screen first becomes
visible. No snippet highlighting, no filters. We take the history store, the visible-range
pagination and the backfill trigger; we improve on grouping (no tab switch: chats and
messages on one page), highlighting and filters.

---

## 2. UX spec

### 2.1 Principles

1. One search box, everything in it: chats, people, messages. No mode to pick first.
2. Results appear while typing; the screen never goes blank while a new query loads
   (previous results stay, dimmed, until replaced).
3. Honest coverage: always say what was searched ("this device, last 3 months" / "server,
   all history") instead of silently missing results.
4. Keyboard and touch are first-class: every action reachable by both.
5. Opening a result and coming back restores the query, filters and scroll position.

### 2.2 Entry points

- **Phone:** a persistent search pill at the top of the inbox ("Search chats and messages"),
  replacing the magnifier icon on the inbox only. Tap to focus; results replace the chat list
  in place. Back clears focus first, then the query (current `PlatformBackHandler` behaviour).
- **Desktop:** the same search box is **always visible** at the top of the inbox (decision 5).
  - In the inbox, **Ctrl+K** (existing binding) focuses it; it is now global. `/` with nothing focused does the same (Beeper/Slack habit) [later].
  - **Ctrl+Shift+F** from anywhere (any window, any destination): jump to global search with
    the current text selection or empty query.
  - In a conversation, **Ctrl+K** keeps the in-chat search (instant filter of loaded
    messages, as today), now with a "Search full history of this chat" row and an
    "All chats" scope toggle that hands the query over to global search.
- The command bar (Ctrl+Shift+K) gets `search <query>` [later].

### 2.3 Results page (query not empty)

```
[ Search chats and messages_______________ (x) ]
[Chat v] [Person v] [Network v] [Date v] [Type v]          <- filter chips, scroll horizontally
 CHATS                                                     <- up to 4 rows, "Show all (12)"
  (avatar+network badge) Mario Rossi            WhatsApp
  (avatar)               Plan B Forum team      Telegram
 MESSAGES                         Newest first . 1,240+    <- source note on the right
  (avatar) Mario Rossi > Mario Rossi   WhatsApp   12 Nov
           ...ci vediamo al **ristorante** alle 8...
  (avatar) Anna > Forum 2027 staff     Telegram   3 Oct
           ...il **ristorante** in piazza e' prenotato...
  ... infinite scroll ...
 (i) Searched this device (last 3 months) and the server (all history of unencrypted chats)
```

- **Chats** group: rooms whose name, private name or DM partner name contains the query
  (current inbox logic, plus diacritic-insensitive matching). Shows network badge, unread
  badge, account disambiguation if more than one account. Enter/tap opens the chat. "Show all"
  expands the group in place.
- **People** [later]: contacts from DMs and room members, then the server user directory.
  In v1, DMs already appear under Chats by partner name.
- **Messages** group: newest first. Each row:
  - sender avatar; line 1: **sender name** > **chat name** (sender omitted in DMs when it
    is the partner), network badge, date (time if today, weekday if this week, `12 Nov` this
    year, `12 Nov 2024` older);
  - line 2: snippet of about 120 characters centred on the first match, with every matched
    word in **bold** and an ellipsis where cut; media shows a type icon + filename/caption;
  - a lock icon for encrypted rooms [later], a cloud icon on server-only results [later].
- **Opening a message** opens the chat focused on that event (`CreateTimelineParams.Focused`),
  with the existing jump highlight. On desktop dual-pane, it opens in the conversation pane
  and the results stay visible on the left, so Up/Down + Enter walks through hits. On phone,
  Back returns to the results page exactly as it was.

### 2.4 Filters

Chips under the search box; each opens a small picker (bottom sheet on phone, popup with type
to filter on desktop). Active chips show their value and an (x).

| Filter | Values | How it is applied |
|---|---|---|
| Chat | any room (type to find) | local: client-side room filter (or SDK patch); server: `filter.rooms` |
| Person | any user seen in DMs/rooms (type to find) | local: `sender:"@id"` pushed into the index query; server: `filter.senders` |
| Network | WhatsApp, Telegram, Signal, ... , Matrix (unbridged); built from `bridgeState.protocol` of joined rooms | rooms of that network: local client-side, server `filter.rooms` |
| Date | Any time, Last 7 days, Last 30 days, Last 12 months, Custom range | local: `date:[from TO to]` in the index query; server: post-filter, stop paging below `from` |
| Type | Links, Media (images/video), Files, Voice | links: `+(http OR https)` in the query + server `contains_url`; others: client-side filter on result content |

Filters work without a text query when they can be pushed down: "everything from Mario last
week" is `sender:` + `date:` only. A "Type only" search (all voice notes) is not possible with
the index (no msgtype field); in a single chat we point to the existing media gallery
(`CreateTimelineParams.MediaOnly`) instead.

Inline operators for the keyboard (`from:mario in:forum after:2026-10-01 has:link`) mirror the
chips and turn into chips when typed [v1 if time allows, else v1.5].

### 2.5 Scope

- Inbox search = **all chats** (all logged-in accounts, merged by time; account shown when
  more than one is visible).
- In-chat search = **this chat**, with a segmented toggle `This chat | All chats`. Switching
  keeps the query and filters (switching to All chats sets nothing; switching back sets the
  Chat filter).
- A chat's context menu gets "Search in this chat" (opens global search with the Chat filter
  set) [later].

### 2.6 Recent searches and empty query

With the box focused and empty: **Recent** (last 10 queries, each with remove (x), and
"Clear"), then **Recent chats opened from search** (last 5). Stored locally in a NowMe JSON
file under the app config dir; can be disabled in settings. Desktop: Up/Down in the empty box
walks recent queries (fills the existing TODO in `handleSearchEvent`).

### 2.7 States

| State | What the user sees |
|---|---|
| Typing, first results not yet in | Previous results dimmed + thin progress line under the box (no spinner flashing; only shown after 150 ms). |
| No results | "No messages for *ristorante*" + what was searched + suggestions: remove filters, try fewer words, "Search server" if it was off. |
| Index still building | Banner at the top of Messages: "Indexing message history on this device: 120 of 340 chats" (or indeterminate "Indexing recent history" if we keep the stock SDK) with a small (i) explaining that the server already covers unencrypted chats. |
| Server unreachable / offline | Inline note "Server search unavailable, showing results from this device only". Local results still shown. |
| Search disabled (index off) | Chats-only search + a card "Turn on message search" linking to the setting. |
| Partial word | Chats match substrings instantly; messages match prefixes of every word, locally (SDK patch) and on the server. |

### 2.8 Keyboard map (desktop)

| Key | Action |
|---|---|
| Ctrl+K (inbox) / Ctrl+Shift+F (anywhere) | Focus global search |
| Typing | Live results |
| Down / Up | Move from box into results and between rows (existing focus system) |
| Enter | Open selected result (chat or message) |
| Ctrl+Enter | Open in a new window / other pane (existing navigation conventions) |
| Tab / Shift+Tab | Move between box, filter chips and result groups |
| Alt+Down on a chip | Open its picker |
| Esc | Leave results -> box; again clears the query; again closes search |
| Up/Down in empty box | Recent queries |

### 2.9 Performance targets

Measured on Giacomo's real account (expect ~1,000+ joined rooms).

| Metric | Target (desktop) | Target (phone) |
|---|---|---|
| Chats group update after a keystroke | < 30 ms | < 50 ms |
| Debounce before message search | 150 ms | 200 ms |
| First page of local message results | p50 < 150 ms, p95 < 400 ms | p50 < 300 ms, p95 < 800 ms |
| First page of server results (own Synapse) | p50 < 500 ms | p50 < 700 ms |
| Next page while scrolling | no visible stall: prefetch when within 10 rows of the end | same |
| UI thread | never blocked; all search work on IO/Default dispatchers | same |
| Backfill impact | no visible jank or sync delay while it runs (SDK low priority, foreground pacing) | plus: Wi-Fi only by default |
| Index size | reported in diagnostics; expected well under the event cache size | same |

### 2.10 v1 vs later

| v1 (this 4-6 day plan) | Later |
|---|---|
| Local index on, SDK backfill: 12 months desktop, 3 months phone (Wi-Fi only) | Deeper or full-history backfill, per-chat "index all history" action |
| Global search in inbox: Chats + Messages groups, snippets with highlight | People group from user directory |
| Jump to message in context, state restore on back | Thread-aware jump (open thread pane) |
| Filters: chat, person, network, date, type (links/media/files/voice) | Inline operators if not done in v1; saved searches |
| Scope toggle in conversation search | "Search in this chat" in room context menu |
| Recent searches (queries + chats) | Media grid results with thumbnails |
| Server `/search` for unencrypted rooms, merged with local (days 5-6) | Relevance sort option (server rank) |
| Indexing banner with % (SDK patch) | Exact per-room coverage indicator |
| Keyboard map above | `/` shortcut, command bar `search` |

---

## 3. Implementation plan

### 3.1 Architecture

```
SearchBar (existing) --onSearchType--> InboxViewModel (SearchProvider, existing)
                                            |  forwards query when NowMe search is on
                                            v
                              NowMeGlobalSearchViewModel  (composeApp, new)
                 query+filters (StateFlow) -> debounce -> flatMapLatest
                  |                    |                         |
        ChatMatcher (in-memory)   LocalMessageSource         ServerMessageSource
        rooms from InboxViewModel  per session:              per session, unencrypted
        / room list               NowMeMessageSearch          rooms only: Synapse /search
                                  (matrix module, new)        via Ktor (composeApp, new)
                                  -> SDK SearchService                  |
                                         \_______ ResultMerger _________/
                                     newest-first k-way merge, dedupe by eventId,
                                     client-side room/network/type filters, auto-paginate
                                                     |
                               SnippetBuilder (highlight) + RoomInfo/bridge lookup
                                                     |
                                       NowMeSearchResults (Compose UI, new)

SearchBackfillController (matrix module, new): after first sync, per session,
  Client.runSearchBackfill(FOREGROUND); re-run on search open if finished long ago;
  exposes state Idle/Running/Done(+progress if SDK patch) to the UI.
```

### 3.2 New files (all in NowMe packages)

`matrix/src/main/java/chat/schildi/matrixsdk/nowme/search/`
- `NowMeSearchQuery.kt`: data class (text, senders, dateFrom/To, linksOnly) + `toTantivy()`:
  escapes user words (same rules as `TantivyQueryEscaper`, copied because that file is
  `internal` to the imported package) and appends `sender:` / `date:[..]` / link clauses.
  Last-word handling (phrase-prefix when 2+ words, if R1 confirms it helps).
- `NowMeMessageSearch.kt`: wraps `Client.searchService()` like `RustMessageSearch` but takes
  a raw tantivy query; reuses the public `MessageSearchResultsProcessor` /
  `MessageSearchResultMapper`. Returns the existing `MessageSearch` API so UI code is shared.
- `SearchBackfillController.kt`: calls `innerClient.runSearchBackfill(...)` (via
  `(client as RustMatrixClient).innerClient`, as `DefaultMatrixRtcBackendFactory` already
  does), tracks the `TaskHandle`, exposes a `StateFlow<BackfillState>`, stops on logout.

`composeApp/src/jvmMain/kotlin/chat/schildi/revenge/nowme/search/`
- `NowMeSearchState.kt`: UI state (query, filters, chats, messages, coverage, banners).
- `NowMeGlobalSearchViewModel.kt`: debounce, cancellation, per-session sources, merge,
  auto-pagination for sparse client-side filters (cap: 10 pages per request), visible-range
  pagination.
- `ResultMerger.kt`: pure k-way merge + dedupe + client-side filters (unit-tested).
- `SnippetBuilder.kt`: body extraction per content type, diacritic-insensitive matching
  (`java.text.Normalizer` NFD), window selection, `AnnotatedString` bold spans (unit-tested).
- `ChatMatcher.kt`: chats/DM matching and ranking (prefix of word > substring), diacritic
  folding (unit-tested).
- `ServerSearchClient.kt` (day 5): Ktor `POST /_matrix/client/v3/search`, request/response
  DTOs (kotlinx.serialization), 401 retry, `next_batch` paging, maps to a common
  `SearchHit(roomId, eventId, sender, ts, body, source)`.
- `SearchHistoryStore.kt`: recent queries/chats, JSON file in the NowMe config dir.
- `NetworkCatalog.kt`: network list from `bridgeState.protocol` of joined rooms.
- `ui/NowMeSearchResults.kt`, `ui/MessageResultRow.kt`, `ui/ChatResultRow.kt`,
  `ui/SearchFilterChips.kt`, `ui/FilterPickers.kt`, `ui/IndexingBanner.kt`,
  `ui/RecentSearches.kt`.

`composeApp/src/desktopTest/kotlin/chat/schildi/revenge/nowme/search/`: tests for
`NowMeSearchQuery`, `SnippetBuilder`, `ChatMatcher`, `ResultMerger`, server DTO parsing
(recorded JSON fixtures, anonymised).

Strings: a `nowme_search_*` block in the string resources (new keys only).

### 3.3 Touch points in existing (upstream) files

Kept to a handful of small, clearly marked (`// NowMe`) edits:

| File | Change |
|---|---|
| `matrix/.../featureflag/api/FeatureFlags.kt` | `MessageSearch.defaultValue = true` (one line). |
| `preferences/.../ScPrefs.kt` | default of `AUTOMATIC_BACK_PAGINATION` to `true` for NowMe (one line), or override in `StaticRevengeSdkConfig`. Needed by the SDK backfill. |
| `compose/destination/inbox/InboxScreen.kt` | when the query is non-blank and NowMe search is on, render `NowMeSearchResults` instead of the room list (~5 lines). Empty focused box: `RecentSearches`. |
| `compose/destination/inbox/InboxTopNavigation.kt` | persistent search box instead of the icon, phone **and desktop** (decision 5) (~5 lines). |
| `model/InboxViewModel.kt` | forward `onSearchType/Enter/Cleared` to the NowMe view model (~5 lines). |
| `model/conversation/ConversationViewModel.kt` + `ConversationScreen.kt` | "Search full history of this chat" row and scope toggle when in-chat search is active (~15 lines). |
| `config/.../keybindings/Action.kt`, `keybindings-default.toml`, `KeyboardActionHandler.kt` | new `Action.Global.NowMeSearch` bound to Ctrl+Shift+F; Up/Down recent queries (~20 lines). |
| `matrix/.../impl/RustMatrixClient.kt` | start/stop `SearchBackfillController` next to the commented-out backfill scheduling (~4 lines). |

No changes to Element X search files; if upstream (Revenge) enables search later, our files
sit beside theirs.

### 3.4 Query pipeline

1. User types; `queryFlow` + `filtersFlow` -> `debounce(150/200 ms)` -> `flatMapLatest`
   (cancels the previous run).
2. Chats: `ChatMatcher` over the rooms list already loaded by the inbox (instant, every
   keystroke, no debounce).
3. Local messages: for each session, one long-lived `NowMeMessageSearch` (one SDK
   `SearchService` per screen, never per keystroke) -> `setQuery(toTantivy())`. Results are
   newest-first already.
4. Server messages (if enabled and the session has unencrypted rooms in scope): one request
   with `order_by=recent`, `filter.rooms` limited to unencrypted rooms (or to the Chat/Network
   filter), `filter.senders`, `contains_url`. Started in parallel with step 3.
5. `ResultMerger`: k-way merge by timestamp, dedupe by `eventId` (prefer the local copy: it
   has resolved content and profile), apply client-side filters, emit. Server hits arriving
   after the first render are only inserted below the visible rows to avoid jumps.
6. If client-side filters leave fewer than 20 rows and a source is not at the end, paginate
   that source again (cap 10 pages per request; then show "Load more").
7. Snippets are built lazily per visible row (`SnippetBuilder`), cached by `eventId+query`.

### 3.5 Backfill job

- On client ready (after first sync) and if not already done in this process:
  `runSearchBackfill(FOREGROUND)`. Also kicked when global search opens and the last run
  finished more than 6 h ago (Element X does it on search open).
- Phone: only on unmetered network by default (setting: Always / Wi-Fi only / Off), stop when
  the app goes to background (we have no WorkManager on desktop and do not wire it on
  Android in v1).
- Progress: stock SDK gives only running/finished -> indeterminate banner. With the SDK patch
  (see 3.7) we get `rooms done / total` and week `n / 13`.
- Settings card (NowMe section): message search on/off, backfill mode, index size (already
  computed in `RustMatrixClient` cache size reporting), "Rebuild index" (`clearCache` path).

### 3.6 Server search details

- Only for rooms known to be unencrypted (`RoomInfo.isEncrypted == false`; `null` = unknown is treated as encrypted), and only for the
  session's own homeserver.
- Map raw events: body from `content.body` (+ `filename`/caption for media), sender name from
  room member cache (`room.userDisplayName`) with the mxid localpart as fallback.
- Opening a server-only hit uses the same focused timeline (the SDK fetches `/context`).
- Setting "Use server search for unencrypted chats" (default on: it is our own server).

### 3.7 SDK patch (approved; items 1-4 done in phase 1, see section 8)

A small patch set on a NowMe branch of the `matrix-rust-sdk` submodule fork, ~150 lines of
Rust, each item independent:
1. Prefix matching on `body` (`QueryParser::set_field_fuzzy(body, prefix=true, distance=0)`)
   -> true as-you-type results for the last word. One line.
2. `SearchService.set_query_in_rooms(query, room_ids)` exposing the core's existing
   `room_set` -> exact room/network/DM scoping without client-side over-fetching.
3. Backfill progress listener + configurable depth (replace the hard-coded 13 weeks).
4. Accent folding tokenizer (`AsciiFoldingFilter`) + bump the `reindexed-v1` marker so
   existing indexes are rebuilt -> `perche` finds `perché`.
5. Optionally a typed `/search` wrapper so server search reuses SDK auth/refresh.

Cost: each SDK bump from upstream needs a rebase of this branch (low conflict risk: new
methods, one tokenizer line) plus a full Rust rebuild on gz-vm.

---

## 4. Risks and unknowns

| # | Risk / unknown | Impact | Mitigation |
|---|---|---|---|
| R1 | No single-word prefix in the local index (verified in tantivy 0.27 source). | Typing "rist" finds no local messages until "ristorante" is complete. | Debounce-to-word-boundary UX (2.7); server search does prefix for unencrypted rooms; SDK patch item 1 fixes it properly. |
| R2 | Global search cost with ~1,000+ rooms: each query opens and searches every room index before the first page. | First-page latency on phone may miss targets. | Measure on day 1; keep one `SearchService` alive; pre-open indexes when search is focused; SDK patch item 2 lets us restrict scope. |
| R3 | Client-side room/network filters on a global newest-first stream are sparse. | "In chat X" may need many pages. | Auto-paginate with cap; prefer server `filter.rooms` for unencrypted chats; SDK patch item 2. |
| R4 | SDK backfill depth is fixed at 3 months and has no progress. | Older history only via server (unencrypted) or manual scrolling (encrypted). | Server search covers bridged history; SDK patch item 3; per-chat "index all history" later. |
| R5 | Enabling automatic back-pagination changes other SDK behaviour (background pagination for latest events/unreads) and storage growth (event cache for 3 months of every chat). | More disk/network on phone. | Wi-Fi-only default on phone; watch sizes in diagnostics; can turn backfill off and rely on server. |
| R6 | Synapse search specifics (English stemming, prefix behaviour, speed on our DB) unverified. | Italian queries may rank/match oddly. | Day 1 check with a few real queries from the client; post-filter; local results complement. |
| R7 | Raw HTTP auth (token refresh, OIDC) outside the SDK. | Occasional 401s. | Retry once after re-reading the session; SDK patch item 5 if annoying. |
| R8 | No accent folding / no CJK segmentation locally. | Missed hits for unaccented typing. | Diacritic-insensitive chat matching and highlighting in Kotlin; SDK patch item 4. |
| R9 | Index deleted whenever the flag is off at startup (factory behaviour). | Accidental rebuilds. | Flag is hard-on in NowMe; the user toggle only pauses backfill/search UI, not the index. |
| R10 | No test infrastructure in app modules; UI testable only by Giacomo (gz-vm is headless). | Slower feedback on UI. | Pure logic in testable classes; daily desktop build for him to try; Android APK at day 4 and day 6. |
| R11 | Upstream merges touching inbox/keyboard files. | Merge conflicts. | Touch points small and marked `// NowMe`; listed in 3.3 and to be added to NOWME.md. |

---

## 5. Day-by-day plan

**Day 1: enable and measure (go/no-go for the design details)**
- Flip `MessageSearch` flag and automatic back-pagination for NowMe; `SearchBackfillController`.
- `NowMeSearchQuery` (+ tests), `NowMeMessageSearch`, a debug command/log that runs a query
  and prints timing and hit counts.
- Giacomo runs the desktop build on his account: backfill duration, index size, latency for
  5-10 real queries, `sender:`/`date:` pushdown works, Synapse `/search` sample (read-only,
  from the client) to confirm prefix/Italian behaviour.
- Decide: SDK patch yes/no, server search default.

**Day 2: search model**
- `NowMeGlobalSearchViewModel`, `ChatMatcher`, `ResultMerger`, `SnippetBuilder`,
  `SearchHistoryStore`, `NetworkCatalog`; multi-session; pagination; tests for all pure parts.

**Day 3: UI and navigation**
- Inbox results page (phone + desktop), rows with highlight, states (loading, empty, no
  results, indexing banner, disabled), recent searches, phone search pill.
- Open result -> focused conversation; dual-pane behaviour on desktop; back restores state.
- Keyboard: Ctrl+Shift+F, focus/Up/Down/Enter/Esc, recent queries on Up/Down.

**Day 4: filters and scope** *(cut line for a 4-day v1: local-only search)*
- Chips + pickers (chat, person, network, date, type), pushdown vs client-side, inline
  operators if time allows.
- Conversation: "Search full history of this chat" + This chat / All chats toggle.
- First Android APK for Giacomo's phone.

**Day 5: server search (hybrid)**
- `ServerSearchClient` + DTO tests with fixtures, merge/dedupe, coverage note, offline/401
  handling, setting.

**Day 6: polish and performance**
- Measure against 2.9 on desktop and phone, tune debounce/page sizes, pre-open indexes,
  phone backfill policy (Wi-Fi only), settings card, NOWME.md section, final APK + desktop
  build. Buffer for fixes.

If the SDK patch is approved: +1 to 1.5 days (best placed right after day 1, since the Rust
rebuild is long), or as a v1.5 follow-up.

---

## 6. How to test

- **Unit tests (headless, on gz-vm):** `composeApp/src/desktopTest/...` for query building,
  snippet/highlight, chat matching, merging/dedupe, server DTO parsing. Run with
  `ssh gz-ts` then `~/build/nowme-build.sh search-tests :composeApp:desktopTest` (log in
  `~/build/logs/search-tests.log`).
- **Builds:** desktop `:composeApp:createReleaseDistributable` and Android
  `:androidApp:assembleDebug` via the same script; artifacts copied from gz-vm to Giacomo's
  PC/phone.
- **Manual test script for Giacomo (desktop, then phone), ~15 min:**
  1. Fresh start: indexing banner appears; app stays responsive; chats open normally.
  2. Type a contact name: chat appears in Chats instantly.
  3. Type a word from a recent WhatsApp message: hit appears with highlight; Enter/tap jumps
     to it, highlighted; Back returns to the same results.
  4. Same for an older (more than 3 months) Telegram message: found via server.
  5. A message in an encrypted native room: found locally.
  6. Filters: person + last 7 days without text; network = Signal; type = links.
  7. In-chat search -> "All chats" toggle and back.
  8. Airplane mode: local results + "server unavailable" note.
  9. Recent searches appear, can be removed and cleared.
- **Performance:** debug log lines with timings per stage (chats, local first page, server
  first page), compared with 2.9.

---

## 7. Open questions for Giacomo (answered: see section 0)

1. **SDK patch:** OK to carry a small NowMe patch on our own fork of the
   `matrix-rust-sdk` submodule (prefix matching, room scoping, backfill progress and depth,
   accent folding)? Better as-you-type results and accurate filters, at the cost of rebasing
   on each SDK update.
2. **Server search:** use Synapse `/search` for unencrypted (bridged) chats by default?
   Gives full history without indexing on the device. Is the Synapse DB PostgreSQL?
3. **Local backfill depth and phone policy:** stock 3 months is fine, or deeper on desktop
   (needs the patch)? On the phone: always, Wi-Fi only (proposed), or off (server only)?
4. **Inbox behaviour:** OK that the inbox search box becomes the global search (chats +
   messages) instead of only filtering the chat list?
5. **Shortcut:** Ctrl+Shift+F for global search from anywhere, Ctrl+K unchanged?
6. **Accounts:** search all logged-in accounts together by default?
7. **Recent searches:** OK to store them on disk (local only), on by default?
8. **Ordering:** newest first (Beeper-style, the only order the local index supports), with
   relevance as a later option?

---

## 8. Phase 1 (Day 1 + SDK patch): what was done

### 8.1 SDK fork

- Fork: `giacomozucco/nowme-matrix-rust-sdk` (of `SchildiChat/matrix-rust-sdk`), branch
  `nowme/search` = SchildiChat `ad832aba` + one commit. The app's `.gitmodules` points to it;
  nothing else in the build changes (see NOWME.md).
- `matrix-sdk-search` (`src/nowme.rs` + one line each in `schema.rs`, `index/mod.rs`,
  `index/builder.rs`, `lib.rs`): body tokenizer `nowme_folded_v1` = tantivy default +
  `AsciiFoldingFilter`; `QueryParser::set_field_fuzzy(body, prefix = true, distance = 0)`, so
  every query term on the body is a prefix. `sender`/`date`/event-id fields are unchanged and
  exact. Phrases (quoted, or words the tokenizer splits, e.g. URLs) stay exact.
- **Index format:** the tokenizer name is part of the tantivy schema. Opening an index written by
  the stock SDK fails the schema check; the encrypted builder (the one the app uses) already
  deletes and recreates on any open error, and the unencrypted builder now does the same on a
  schema mismatch. The `reindexed-v1` marker becomes `reindexed-v2-nowme`, so the next backfill
  re-indexes everything stored in the event cache in the new format. Tested with a real
  stock-format index on disk.
- `matrix-sdk`: `GlobalSearchBuilder::only_rooms(&[OwnedRoomId])` (exact scope; other rooms'
  indexes are not even opened); `EventCache::run_search_backfill_with(strategy,
  SearchBackfillDepth { max_weeks, weeks_per_step }, on_progress)`, with
  `SearchBackfillProgress { phase: Reindexing|Sweeping|Finished, total_rooms, rooms_reindexed,
  step, total_steps, rooms_in_step, rooms_done_in_step, rooms_drained, weeks_done, max_weeks }`.
  `run_search_backfill` keeps the stock behaviour (13 weeks, no progress).
- `matrix-sdk-ui`: `SearchService::set_query_in_rooms`. FFI: `SearchService.setQueryInRooms(query,
  roomIds)`, `Client.runSearchBackfillWithDepth(strategy, depth, listener)` with
  `SearchBackfillProgressListener.onProgress`.

### 8.2 App

- `FeatureFlags.MessageSearch` default `true`; `ScPrefs.AUTOMATIC_BACK_PAGINATION` default `true`
  (still switchable in developer options; without it the backfill is a no-op and the controller
  reports `Unavailable`).
- `chat.schildi.matrixsdk.nowme.search` (matrix module):
  - `NowMeSearchQuery`: text + senders + date range + links-only + room set -> tantivy query
    (escaping copied from Element X's `TantivyQueryEscaper`; each word required, prefix by the SDK).
  - `NowMeMessageSearch`: `MessageSearch` over the SDK `SearchService`, taking a
    `NowMeSearchQuery`; uses `setQueryInRooms` for exact scope; a blank query clears results.
  - `NowMeSearchEnvironment` / `NowMeBackfillPolicy`: desktop 52 weeks in 4-week sweeps, always;
    phone 13 weeks week by week, unmetered network and app in foreground only.
  - `SearchBackfillController`: one per session (started in `RustMatrixClient` when the index is
    on), waits for the first sync, runs `runSearchBackfillWithDepth(FOREGROUND, ...)`, cancels
    when the policy blocks it and restarts when allowed, exposes `StateFlow<NowMeBackfillState>`
    (Idle / Waiting / Running(progress) / Done / Unavailable) for the indexing banner;
    `rerunIfOlderThan()` for "search opened".
  - `NowMeSearchProbe`: `NOWME_SEARCH_PROBE='q1|q2' nowme` logs time to first page and hit count
    per query (by position, never the text) after the first sync and after the backfill.
- Android: `AndroidNowMeSearchEnvironment.start()` in `RevengeApplication` sets the phone policy
  and tracks `NET_CAPABILITY_NOT_METERED` on the default network.
- Tests: `composeApp/src/desktopTest/.../nowme/search/NowMeSearchQueryTest.kt`.

### 8.3 Tests and measurements (gz-vm, 2026-12-19)

- Rust: `matrix-sdk-search` 34 passed (10 new NowMe tests); `matrix-sdk` search tests 24 passed
  (3 new: depth steps, progress fraction, progress reporting; plus `only_rooms`);
  `matrix-sdk-ui` 3 + 1 integration passed; `cargo check -p matrix-sdk-ffi` clean. matrix-sdk
  tests need `--features experimental-search,bundled-sqlite` (no system libsqlite3 on gz-vm).
- `:composeApp:desktopTest`: `NowMeSearchQueryTest` 10/10.
- Builds: `:androidApp:assembleDebug -PandroidAbi=arm64-v8a` OK; desktop
  `:composeApp:syncReleaseLinuxPackageRoot` with the Debian 12 compat toolchain (Temurin + zig)
  OK, glibc check passed.
- Synthetic corpus, **index level only** (no event loading), release build, encrypted on-disk
  indexes, 4-20 random words per message
  (`cargo test -p matrix-sdk-search --release nowme::tests::measure -- --ignored --nocapture`):

  | Corpus | Index size | Open all room indexes | Query over all rooms (first 100 hits per room), p50 / p95 |
  |---|---|---|---|
  | 200 rooms x 500 msgs | 9.6 MB (96 B/msg) | 22 ms | full word 5.3 / 6.4 ms; prefix `rist` 5.0 / 5.1 ms; two prefixes 2.6 / 2.7 ms; no hits 0.5 ms |
  | 1,000 rooms x 100 msgs | 13.2 MB (132 B/msg) | 87 ms | full word 10.4 / 17.9 ms; prefix 9.4 / 10.7 ms; folded `perche` 12.0 / 16.5 ms; no hits 2.7 ms |

  Prefix and folded queries cost the same as full words. Real first-page latency adds event
  resolution (store or `/event`, 10 at a time) and is measured on Giacomo's account with
  `NOWME_SEARCH_PROBE`.

### 8.4 Next (Day 2)

`NowMeGlobalSearchViewModel` (multi-account, debounce, pagination), `ChatMatcher`,
`ResultMerger`, `SnippetBuilder`, `SearchHistoryStore`, `NetworkCatalog`, with tests; then Day 3
UI with the always-visible search box on phone and desktop.
