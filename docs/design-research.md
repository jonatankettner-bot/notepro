# Notability UI research (2026-11-27)

Source: Notability's official help centre (intercom.help/notability), which has current screenshots,
including the Android app. YouTube could not be read from the cloud session (YouTube blocks cloud IPs);
it was reviewed later from a home connection — see "YouTube review" below, which corrects some points here.
Use this for **layout only**. Never copy Notability's icons, colours or branding (see CLAUDE.md).

## Editor toolbar (Android screenshot)
- A floating, rounded card with **two rows**.
- Row 1, tools: pen, pencil, highlighter, eraser, text, rectangle select, insert (+), record (mic),
  hand/finger, laser pointer, zoom view, and a `>` chevron that shows more tools.
- Row 2, the "style tray" of the selected tool: 3 colour swatches (the selected one is ringed) and `+`,
  then a divider, 3 width presets (dots of growing size, the selected one ringed), then a divider and a
  line-style button (`~` wave).
- Tap the selected tool again to open the full popover:
  - colour wheel, HEX entry and eyedropper;
  - up to 8 "fast" colours per tool, and 64 saved colour slots;
  - size and brush style;
  - `~` toggles pressure sensitivity, dashed lines and dotted lines.
- Eraser popover: **Partial** eraser (cuts strokes; the remaining pieces stay editable) vs **Whole**
  eraser (removes the stroke), plus the eraser size.
  "Auto-deselect eraser" is a setting: after erasing, it switches back to the last tool.
- Pen, pencil, highlighter and eraser can be duplicated, each copy with its own style and colour.
- Toolbox customisation: swipe left and tap the gear. Drag handles reorder tools; a hide button moves a
  tool to "Hidden Tools".
- Tablet Focus Mode: a 4-finger tap hides the toolbars.

## Editor top bar
- Upper-right corner: the Content Manager (page thumbnails) and `⋯` options.
- Undo/redo are in the bar. Gesture option: 2-finger tap = undo, 3-finger tap = redo.
- Options menu: export, template settings, view settings (Seamless vs Single page), note info
  (rename, move to folder, dates, page size), version history, app settings.
- Content Manager tabs: All pages / Bookmarks / Annotated.
  - Drag a thumbnail to reorder pages; grid view toggle.
  - Per-page actions: add page after, cut, copy, create template, clear, delete.
  - Bulk select.

## Paper / templates sheet
- Full sheet titled "Templates", with Cancel and Create/Apply.
- Size dropdown (Letter, Legal, Tabloid, A3–A7, Letter Optimized) and a portrait/landscape toggle.
- "Basic" row of thumbnails: Plain, Rule, Grid, Dot. Each has a `⋮` for spacing options; the
  current one is outlined and badged.
- A row of paper colour circles: white, off-white, cream, black, light grey-blue, tan.
- More sections: Notepads/Education (Hexagonal grid, Cornell, College rule, Manuscript, 2/3 columns),
  then My Templates.

## Library / home (tablet)
- Left sidebar:
  - settings gear and a search field;
  - Home, Notes, Gallery;
  - a "Folders" header with `+`;
  - folders with a coloured dot and a `>` to expand subfolders (up to 6 levels).
- Top right: notification bell, `⋮` (sort, list/grid), and a filled "+ New" button.
- Home page: quick-action cards (Record a lecture / Import a file / Find a template), "Up next to learn",
  then "Favorite notes" as cover cards (title, date, folder tag).
- Long-press a folder: rename, colour, emoji, sort, insert subfolder, delete. Drag notes or folders
  into folders.
- Android: `+` at the bottom right of the library, then Create note. Record, import and scan are at
  the bottom of the page.

## Settings worth copying in spirit
- Default template for new notes, default title (with date).
- Straight lines (draw and hold), shape detection, palm detection, keep device awake.
- Hide status bar and navigation bar in note view.

## Proposed first design round (editor only, no new features)
1. Toolbar becomes a floating, rounded two-row card: tools row (pen, highlighter, eraser) and a style
   tray (colours, `+`, 3 widths).
2. Tap the selected tool again: a popover with more colours, a free colour picker and a width slider.
3. Top bar: back, title, undo/redo, `⋯` (paper moves there).
4. Paper picker as a sheet with thumbnails and paper colours.

## YouTube review (2026-11-27, from a home connection)
Watched the 5 videos listed under Sources (subtitles + frames every 2–6 s). Three show the **Android tablet
app** (two are Notability's own Android tutorials); one is iPad (2026 version), one is iPhone. Text only here,
no screenshots (public repo). Layout only, as above.

### Corrections to the notes above
- **The toolbar is one row by default, not two.** The style tray (row 2) appears only after tapping the
  *selected* tool again, and tapping it again hides it. So the toolbar is short most of the time.
- **The toolbar floats at the top centre of the canvas, not in a bar.** It is a small rounded pill with a
  `•••` grab handle above it (it can be dragged). On iPhone it sits at the bottom. A small down-arrow
  collapses it (shown on iPhone).
- **On the Android tablet there is no classic top bar.** Instead:
  - top-left, floating on the canvas: `<` back and the note title (grey; default title is the date,
    e.g. "Note 2 Nov 2026");
  - right edge: a **narrow vertical floating rail** (rounded card), top to bottom: two page/panel icons
    (one opens the Pages panel and turns blue while it is open; I could not tell for sure what the other
    one does), undo, redo, share, `⋮`;
  - bottom-right of the canvas: a small page counter ("10 of 28").
  - On iPad the same items sit in a top-right cluster (undo, redo, `⋯`, pages) instead of a rail.
- The paper picker on Android is a **centred dialog**, not a full sheet (details below).

### Toolbar row 1 (Android, left to right)
Pen, pencil, highlighter, eraser, text (`Tt`), rectangle select/lasso, insert `+`, mic, a divider,
a hand/"quick tool" icon, and `>` for more tools (laser pointer, ruler/"scale", tape, text…).
The selected tool gets a light grey rounded background behind its icon.

### Style tray (row 2) per tool
- **Pen / pencil / highlighter:** the current colour first (a filled circle with a small `v` — tap it for
  the full palette), then ~4 more colour swatches, a `+`, a divider, **3 width dots** (selected one ringed),
  a divider, and a **line-style button** (`~`).
- **Highlighter** has its own colour set (yellow, green, pink, cyan…), separate from the pen.
- **Eraser:** 3 size dots + two chips **"Whole"** and **"Partial"** (chip with border = selected).
- **Lasso:** two chips, **"Freeform"** and a rectangle mode (label blurry in the video) — no colours or widths.

### Full colour popover (tap the `v` on the current colour)
- Opens under the toolbar. Header "Colors" with an **eyedropper** and a **colour-wheel** button on the right.
- A grid of about **3 rows × 8** swatches. The first slot is a clock icon = recent colours.
- Selected swatch has a ring. Last column includes white/light grey.

### Lasso / selection
- Selection shows a **dashed rectangle** with round handles at the 4 corners (resize) and a short line
  with a dot sticking out of the right side (**rotate handle**).
- Tapping the selection opens a **horizontal context menu above it**: style (colour/width), copy, delete,
  convert to text, convert to math.
- The style popover for a selection: a "Stroke" width slider, about 4 line-style options (solid and
  variants incl. dashed/dotted; hard to read), and the colour grid.

### Eraser behaviour (confirmed)
- "Whole" removes complete strokes; "Partial" cuts them.
- **Auto-deselect eraser is ON by default**: after erasing, the app jumps back to the previous tool.
  It can be turned off in Settings → Note editing → Handwriting & drawing.

### Insert `+` menu
A small dropdown under the `+`: Add files, Add photo, Take photo, Add GIF (Giphy), Add sticker,
Insert math (LaTeX).

### S Pen quick tools (very relevant for us)
- Hover the pen near the screen and press the pen button: a **small radial menu opens at the pen tip**.
  The current tool is in the centre; other tools/colours sit around it (pen, pencil, eraser, a colour dot).
- Note: in NotePro the side button is already the stroke eraser while held. A radial menu could be a
  separate gesture (e.g. a click without drawing). To decide with the owner.

### Pages panel (Content Manager)
- **Docked panel on the right side**, about 1/4 of the screen width; the page stays visible next to it,
  and the right rail moves to the left edge of the panel.
- Header: "Pages", search icon, `⋮`, `×`.
- Filter chips: **All / Bookmarks / Notes** (selected chip is filled). "Notes" = pages you wrote on.
- One column of thumbnails with the page number under each; the current page has a coloured outline.
- **Bookmark: tap the top corner of a thumbnail** (a ribbon icon appears there).
- Each thumbnail has a small `⋯` button → menu: Add page, Cut, Copy, Duplicate, Create template,
  Clear page, Delete (red). A "Select" button at the bottom starts multi-select.
- The search box at the top searches handwriting and PDF text, and highlights the hit on the page.

### Paper / templates dialog (Android)
- Opened from the rail's `⋮` → "Template settings".
- **Centred modal card** titled "Templates" with `×`. Three tabs: **Preset / Gallery / My Templates**.
- An "Edit note cover" row, then "Go to:" chips for categories (Notepads, Academic, Creative, Planning,
  Self care).
- In another version of the same dialog: size dropdown (e.g. Letter) and orientation dropdown (Portrait),
  plus a row of paper-colour dots on the right.
- "Basic Templates": Plain, Rule, Grid, Dots as tall thumbnails. Each has a **star** (favourite) and a small
  options button (line spacing). The applied one has a "Current" badge and a coloured outline.
- Footer: Cancel (text) and **Save** (filled button).

### `⋮` menu in the editor (Android)
Template settings, Save as template, Start study session (Pomodoro timer), Comments, Version history,
App settings, Disconnect stylus.

### Library (Android tablet)
- **Left sidebar**: Home, Notes, Gallery, Shared with me; then "Folders" with `+`. Folders have a coloured
  dot or an **emoji**, and a `>` to expand subfolders.
- Creating/editing a folder opens a small card: name field, then a colour/emoji toggle and an emoji grid
  with search.
- Long-press a folder → Insert folder, Edit, Rename, Delete.
- **Notes page**: search field at the top; tabs **All Notes / Recent / Favorites / Unfiled**;
  "Modified date" sort; a grid of note cards (cover thumbnail, title, date, a folder tag, `⋮`).
- Note card `⋮`: Rename, Favorite, Duplicate, Export, Export options, Open in new window,
  Sort to folder, Copy note ID, Report problem, Delete.
- **Home page**: "Let's get started" with two big cards (**Record a lecture / Take notes**), then
  "Up next to learn" and recent notes. Newer version: a date header, quick actions (Upload flashcards /
  Record a lecture / Import a file) and a "Coming up" list from a connected calendar.
- **Floating blue `+` at the bottom right**; tapping it expands upward into: Import, Templates,
  Document scan, Record a lecture, and **Create note** (the filled main action).
- A new empty note shows three faint shortcuts at the bottom of the page: Record, Import, Templates.

### Other things seen (later stages, not now)
- Text tool: tap to type, or drag with the pen to make a text box; a formatting strip above the keyboard
  (B / I / U, colour, styles).
- Shape detection: draw a shape and hold the pen → it snaps to a clean shape with editable corners;
  tap it → style (line width, line style, line colour, fill colour).
- Split screen: "Open in new window" to put a PDF and a note side by side.
- Audio: tap mic to record, tap again to stop; the icon becomes playback with a progress bar and speed.
  Tapping ink jumps the audio to when it was written.
- Gestures confirmed: 2-finger tap = undo, 3-finger tap = redo.

### What this changes in our proposed first design round
1. Toolbar: a **floating pill at the top centre**, one row; the style tray opens **only on a second tap**
   on the selected tool. Add a grab handle so it can be moved later.
2. **Drop the full-width top bar**: back + title float top-left (title in the start corner for RTL);
   undo/redo, pages, share and `⋮` go in a **narrow vertical rail on the edge** (left edge in RTL — to check
   with the owner which side feels right with the pen hand).
3. Eraser tray: 3 sizes + Whole/Partial chips. Auto-switch back after erasing, with a setting.
4. Paper picker: a centred dialog with Plain/Lined/Grid/Dots thumbnails, paper colour dots, Cancel/Save.
5. Later: a docked Pages panel (right side in LTR → left side in RTL), with All/Bookmarks/Notes chips.

## Recent videos (round 2 research, 2026-11-27)
Only videos from the last ~6 months. Four are Notability's own Android tutorials (Aug–Oct 2026),
one is an independent review of Notability 16 (Aug 2026). Text only, layout only.

### Corrections / additions to the editor notes
- **The rail's top icon opens a "Learn" panel** (AI: smart notes, transcript, chat, flashcards/quiz);
  the second opens Pages. Both are **docked side panels** (~1/3 width) with a header row:
  `←`, a title with a `v` dropdown (e.g. Smart notes ↔ Transcripts), `⋮`, `×`.
- **Recording playback = a second row attached under the tool pill**: skip back, skip forward,
  play/pause, a timeline slider, elapsed time, `⋮`. The `⋮` opens a small "Recordings" card: list of
  recordings (name, date, delete) and "Playback speed" chips 1x / 1.5x / 2x. Tapping a transcript
  timestamp seeks the audio. While recording, the mic icon in the pill turns red.
- Share icon in the rail opens: link sharing toggle (+ "allow editing" checkbox), and export as
  PDF / note / JPEG / PNG with options: password, page range, include audio.
- `⋮` → "Template settings" also opens from the **library** (note card menu): a card with the note
  cover preview, background colour and paper colour pickers.

### Note covers (new)
- A note's library thumbnail is its **cover**, or the first page if it has none.
- `⋮` → Template settings → "Edit note cover" → a "Note cover preview" dialog: the cover with the
  note title + date on a label, and a row of **preset covers** (solid colours / simple patterns).
  The cover can then be decorated with stickers, images and ink.
- Pages panel → a page's `⋯` → "Add note cover" makes that page the cover.

### Templates gallery (new)
- Sidebar item "Gallery": search bar, tabs (Discover / Popular / Trending / Following), horizontal
  shelves with "See all": Academic planners, Templates, Planners…, each card has favourite + share.
- "Save to library" turns a gallery item into a note. `⋮` → "Save as template" saves the current note.
- "My Templates" tab = recent + favourite templates.
- The library `+` button menu has "Templates" as an entry point too.

### Import
- Library `+` → Import: pick a file → a small dialog: "Create new note" vs "Add to existing note",
  title field, folder picker, page selection, then ✓. Android "Open with → NotePro" from other apps
  should create a note directly.

### What an independent reviewer criticised in Notability 16 (things to do BETTER)
- **The floating toolbar covers the writing** when the page is zoomed to the screen width, wherever you
  put it. → Ours: offer a "dock" mode (toolbar in a thin strip above the page, page starts below it) and
  a collapse button; the page fit already leaves room at the top.
- **Few pen types** (basically fountain + ballpoint), little customisation. → Ours: several pen types
  from androidx.ink stock brushes (pen with pressure, marker, pencil-like, highlighter) + width slider.
- **Too many taps / scrolling to switch colours and tools** because the bar is kept short.
  → Ours: keep the 5 quick colour slots always one tap away; allow pinning favourite pens
  (same tool type, different colour/width) as separate pill buttons.
- AI features slow and reloading each time; transcription froze. → Not in scope now; when we add audio,
  keep recording on a background thread and never block ink.

## Round 2 build plan (UI-complete app)
Goal (owner): every main screen exists and looks finished; deep features can be shallow at first.
Order chosen so each step is usable on its own and ships separately:
1. **Storage + library.** Save notes locally (strokes via androidx.ink serialization + JSON metadata).
   Library screen: left sidebar (Home, Notes, Gallery, Settings; Folders with `+`, colour/emoji,
   subfolders), notes grid (cover thumbnail, title, date, `⋮` menu: rename, favourite, duplicate,
   move to folder, delete), tabs All / Recent / Favourites / Unfiled, search box, floating `+`
   (New note, Import, Templates). Editor back button returns here.
2. **Pages panel** docked on the side (right side in our RTL layout is the free side; rail stays
   left): thumbnails, All / Bookmarks / Written chips, page menu (add after, duplicate, clear, delete,
   set as cover), drag to reorder.
3. **Lasso** tool in the pill: freeform / rectangle; selection box with handles; move, resize, rotate;
   context menu: colour, width, copy, cut, duplicate, delete.
4. **More pens + text + shapes**: pen types (pressure pen, marker, pencil), text boxes, shape snap
   (hold at stroke end), ruler later.
5. **Insert `+` menu**: image from gallery/camera, stickers (our own simple set), PDF import as pages.
6. **Settings screen**: tools (auto-return eraser, pressure, prediction, finger draws, palm),
   gestures (2-finger tap undo / 3-finger tap redo), default paper & colour, appearance (light/dark
   theme for the app chrome), toolbar mode (floating / docked), about & updates.
7. **Note covers + template gallery** (simple: our own covers and paper templates).
8. Audio recording + playback row (round 3 unless time allows).

## Round 3 research: the tools still marked "coming soon" (2026-11-28)
Videos: mUyzQaxaEvE (quick text boxes, iPad, 2026-03), YQIVLVWuOFU (text box, web, 2026-01),
DGu_1LlPhM4 (shapes, 2026-01), 7iTtWkYrpJQ (complete guide, iPad, 2025-09), mnSwh6rOLm8 (hide toolbar,
phone, 2025-08). Text only, layout only.

### Text tool (`Tt`)
- Tap `Tt` and tap the page = a text line at that spot; the keyboard opens with a **formatting strip**
  above it: paragraph style (Body / Title / Heading / Caption), font, size with − / + buttons, colour dot,
  **B I U**, bullet / numbered list, checklist, alignment, and a gear at its end.
- The gear opens "Text" settings: **Quick text boxes** (switch) and the quick-box style:
  *Draw text boxes* (drag diagonally with the pen to make a box) or *Scribble* (handwriting in the box is
  converted to typed text).
- A free text box has a floating bar when selected (edit, copy, duplicate, move, delete) and a
  **background** popover: fill style (none / solid / light / stripes) + the colour grid. A text box with
  a yellow fill is how Notability makes a "sticky note".

### Insert `+` / media
- `+` opens a list: photo from gallery, camera, file / PDF, **GIF / sticker picker** (a panel with a
  search box and a "trending" grid), math. Images can also be dragged in from other apps.
- Inserted images and stickers are objects: move, resize from the corners, rotate, delete.

### Sticky note
- A coloured square note placed on the page that holds text (and can be moved / resized). In practice the
  same object as a text box with a fill colour; we can build it as a preset of the text box.

### Shapes
- Confirms what we built in v7: draw + hold = perfect shape with 4 handles. Notability's shapes tool also
  shows "Freeform / Round" chips in its second row (corner style of drawn shapes).

### More tools behind `>`
- **Magnifier** (zoom window for writing small), **laser pointer** (a glowing line that fades after
  about a second, several styles; for presenting / screen recording), **tape** (covers a strip of the
  page, tap to reveal / hide — for hiding answers when practising), **ruler** (on-screen ruler moved and
  turned with two fingers, shows its angle in a circle in the middle, pen strokes along it are straight,
  units follow the page zoom).
- **Toolbox** dialog: the list of all tools with drag handles to reorder and a "hidden tools" section
  below — the user chooses which tools sit in the toolbar.

### Other
- Phone: one tap in the middle of the page hides / shows the toolbar (reading mode).
- Highlighter: the eraser removes highlighter strokes first, then ink under them.

### Round 3 build plan (proposed order)
1. Text tool: tap to type, diagonal drag = text box, formatting strip (style, size ±, colour, B I U,
   lists, alignment), move / resize / delete, saved with the note.
2. Sticky note = text box preset with a fill colour + background popover (none / solid / light / stripes).
3. Insert `+`: image from gallery and camera as a movable / resizable / rotatable object; our own sticker
   set (simple drawings, no GIF service at first).
4. Shapes tool in the toolbar: tap opens the shape list (line, arrow, rectangle, ellipse, triangle …)
   to place a perfect shape directly; corner style chips.
5. `>` more tools: ruler (most useful for a chemistry student), tape (exam practice), laser pointer.
6. Toolbox dialog to reorder / hide tools; tap-to-hide toolbar option.


## Round 4: hands-on review on the owner's tablet (adb, 2026-12-07)
Explored the real app on the owner's Galaxy Tab S10 Ultra (SM-X920, Android 16, 2960x1848 landscape,
280 dpi so **1 dp = 1.75 px**) over USB with adb: screenshots, taps and accessibility dumps (exact labels and
bounds). Notability for Android **1.14.10** (build 1140010). Nothing was written, deleted or changed in the
owner's notes. Text only (no screenshots in this public repo); structure and behaviour only, not icons,
colours or branding. Sizes below are measured, in dp. This round corrects older notes where they differ.

### Editor chrome (Android tablet, as installed)
- **No title in the editor.** Top-start corner: only a floating back button (48 dp card, 24 dp from the
  edges). The note title appears only as a row inside the `⋮` menu (title + "Last synced …", with `>`).
- Status and navigation bars are hidden in note view (settings in Appearance), so the pill sits ~40 dp from
  the screen top.
- **Tool pill**, top centre, buttons 48 x 48 dp, order: Pen, Calligraphy, Pencil, Highlighter, Eraser,
  Select, Media (`+`), Shape, Stickies, a thin divider, Text (`Tt`), `>` More tools. No mic in the main set.
  The selected tool's icon turns accent-coloured (no filled background on this version).
- **Style tray** = a second 48 dp row attached under the pill inside the same card, with a thin divider line
  between the rows and vertical dividers between groups. Tapping the selected tool again toggles the tray.
  **The open/closed state persists when switching tools**: with the tray open, tapping another tool shows
  that tool's tray straight away.
- **Right rail**: 48 dp wide floating card, 24 dp from the right edge: Learn, Pages, Undo, Redo, Share, `⋮`.
  Undo/redo are greyed when there is nothing to undo.
- **Page counter**: a small chip at the bottom right, beside the rail, "1 of 3".
- When a side panel (Pages or Learn, ~322 dp wide, full height, on the right) opens, the rail moves to the
  panel's left edge and **the tool pill re-centres in the space that is left**.

### Style tray per tool (left to right)
- **Pen**: current colour (filled, with a small `v`; tap = colour popover), 2 more colours, `+` add colour |
  3 widths (steps 2, 3, 5 **of 12**) | stroke-style button (`~ v`).
- **Calligraphy**: stroke-style button **first** ("Calligraphy"), then colours and `+` | 3 widths of 12.
- **Pencil**: colours and `+` | 3 widths **of 8** | a stabilization button (no stroke-style button).
- **Highlighter**: own colour set (yellow, lime, magenta by default) and `+` | 3 widths of 12 | stroke style.
- **Eraser**: 3 sizes (6, 8, 10 of 12) | chips **Whole** / **Partial**.
- **Select**: chips **Box** (rectangle) / **Free** (lasso). Nothing else.
- **Shape**: Line, Square, Circle, Triangle, Star, Rhombus, 6-sided polygon | No fill | Stroke colour.
- **Text**: no tray until a text box exists.
- **Stickies**: no tray; opens a floating side card "Sticky Notes": close `×`, 6 colour squares
  (Yellow, Orange, Pink, Teal, Green, Purple), the selected colour's name with a "Select" link, then the
  sticky's paper: Plain (wide) and a grid of Rule half/single/double/triple spacing, Grid half/single/double….

### Popovers from the tray (all bubble popovers with an arrow pointing at their button)
- **Colours** (tap the current colour): header "Colors" with eyedropper and colour-wheel buttons; first row =
  clock icon + 7 recent colours; divider; palette 2 rows x 8; 4 page dots (swipe between palette pages);
  selected swatch has a ring.
- **Width** (tap the selected width): "Width: 3" and a slider with one detent dot per step (12 or 8).
- **Stroke style** (`~ v`): 2 x 2 cards Variable / Fixed / Dashed / Dotted (selected card outlined);
  "Effects": Rainbow / Glitter wide cards; divider; "Stabilization" with value (0.3), slider and an icon button.

### More tools (`>`)
The pill **swaps its contents** (it does not grow): Pointer, Text, Record, Laser, Zoom, Review, Ruler,
Settings, and `<` Hide tools to swap back.
**Edit Toolbox** (Settings): centred dialog "Edit Toolbox" with `×`; a Notes / Whiteboards segmented switch;
"Toolbox" list, each row: hide (`−`), icon, name, **Duplicate** (only for ink tools: pen, calligraphy,
pencil, highlighter, eraser), drag handle to reorder. Hidden tools go to a list below.

### Media `+` menu
From your files, From your photos, Take a photo, Scan documents, Giphy, Add Sticker, Sticky Notes,
Math (LaTeX). Items have a leading icon.

### Rail `⋮` menu
Quick export ("PDF, all pages" as a subtitle), Export options | Template settings, Save as template,
**View settings** (expands inline with toggles: Single page, Content matches theme, Status bar),
Start study session, Comments, note title + "Last synced …" `>`, Version history, App settings |
Disconnect stylus. Each item has a trailing icon; groups are separated by dividers.

### Share dialog (rail)
Centred card: Share "<title>"; segmented Export / Gallery; "Share a link, a PDF, a note or an image.";
chips Link / PDF / Note / JPG / PNG; "Link sharing" switch; checkbox "Anyone with a link can edit";
Cancel / Share link.

### Templates dialog (`⋮` → Template settings)
- Centred card ~765 x 640 dp over a dimmed editor: "Templates" + `×`; segmented Preset / Gallery /
  My Templates; an "Edit note cover" row with `>`; "Go to:" chips (Notepads, Academic, Creative, Planning,
  Self care) that scroll the list; section "Basic Templates": Plain, Rule, Grid, Dots as tall cards
  (name under the preview, star = favourite at top-end, "Current" badge at top-start with an accent outline,
  `⋮` options at bottom-end → Edit / Set as default); then "Notepads": College Rule, Cornell Note,
  Engineering Grid, Hexagonal Grid … (horizontal row). Footer: Cancel (text) and Save (filled).
- **Edit** opens a "Template settings" sub-page in the same card (back arrow): preview card, Background
  colour (swatch), Size (Letter), Orientation (Portrait), and the spacing slider ("Grid spacing: 2").
  So size, orientation, colour and spacing live per template, not on the first page of the dialog.

### Pages panel (rail → Pages)
Header "Pages", search, `⋮` (→ Select), `×`. Chips: All / Bookmarks / Notes / **Outline** (new).
One column of page thumbnails; each has a bookmark ribbon button at top-start and `⋮` at top-end, and its
number underneath; the current page is outlined in the accent colour. Page `⋮`: Add page, Cut, Copy,
Duplicate, Create Template, Add Note Cover, Clear Page, Delete.
**Learn** panel: same frame; empty state "No study materials, yet!" with one line of explanation.

### Library
- Sidebar ~316 dp wide, rows 48 dp: Home, Notes (with a note count at the end), Gallery, Shared with me;
  divider; "Folders" with `+`; folders with a coloured dot. Selected row = rounded grey highlight.
- **Home**: icon + date ("Monday, December 7"), a row of 4 quick-action buttons (Create whiteboard,
  Upload flashcards, Record a lecture, Import a file), a "Coming up" card (calendar), "Recent notes" cards.
  Top-end: `⋮` (Home options) and the account avatar.
- **Notes**: full-width search field + avatar; tabs All Notes / Recent / Favorites / Unfiled with an underline
  indicator; "Modified Date ↑" sort button (menu: Name, Created Date, Modified Date | Oldest to Newest,
  Newest to Oldest) and a list/grid toggle at the end.
- Note card ~312 x 413 dp, 16 dp gaps: title + `⋮` on top, page preview, footer = date and a folder chip
  ("Unfiled"). Card `⋮`: Rename, Favorite, Duplicate, Export, Export Options, Add Note Cover |
  Open in New Window, Sort to Folder, Report Problem With Note | Delete (menu items have leading icons).
- **FAB** 64 dp, bottom-end. Tap: labelled pill buttons stack upward, right-aligned: Import, Bulk import,
  Templates, Document Scan, Whiteboard, and **Create Note** (the only filled one, just above the FAB).
- Folder long-press: Insert folder | Edit, Rename | Delete.

### Settings (avatar → Settings)
- **Two-pane**: list on the start side (~388 dp): Account, Manage Subscription, Calendars, AI Customization,
  Appearance, Note Editor, About, Help, Recently Deleted; app version at the bottom. Detail on the right.
  Sub-pages (e.g. Note Editor → Gestures) replace the detail pane with a centred title and a back arrow.
- Appearance: Match system appearance, Content matches theme, Keep device awake, Hide status bar in note
  view, Hide navigation bar in note view; "Themes" grid of cards (Core Light, Core Dark, Dark Blue,
  Jet Black, Spring, Summer, Fall, Winter, …).
- Note Editor: "Document defaults" (Note title, Template, Text box paper); "More options": Typing,
  Handwriting & drawing, Gestures.
- Handwriting & drawing: Language, Straight lines, Shapes detection, Auto-deselect eraser, Stabilization
  (0.3); each row has a one-line explanation under its name.
- Gestures: Undo/redo as a radio list (2 finger tap / 2 finger double tap / 3 finger swipe / None),
  Focus mode (4 finger tap / None), "Stylus side button" (info: on Samsung the S Pen button opens Quick Tools),
  Zoom View (tap and hold), Stylus: Draw with fingers, Swipe to switch tools.
- Typing: Font (Inter), Size `−` 14 `+`, Style B / I / U, Line spacing 1.0, Colour; Tap anywhere.

### What this suggests for NotePro (to decide with the owner)
1. Keep the tray's open/closed state when switching tools; second tap on the selected tool toggles it.
2. When the Pages panel opens, move the rail to its edge and re-centre the pill in the remaining space.
3. Put the page counter chip beside the rail, bottom-end (mirrored in RTL).
4. Template dialog: per-template "Edit" sub-page (paper colour, size, orientation, spacing slider) instead of
   putting everything on the first page; "Current" badge + favourite star on cards.
5. Library FAB: labelled pills stacking upward, with "new note" as the only filled one.
6. Settings: two-pane layout on the tablet; one-line explanation under every switch.
7. Note title: Notability hides it in the editor; we keep ours visible (the owner asked for title + back).


## Round 5: inside a note (hands-on)
Same set-up as round 4 (owner's tablet over adb, Notability for Android 1.14.10), but this time working
**inside one new note** made for the test ("בדיקה"); no other note was opened, changed or deleted, nothing was
imported from the tablet, nothing was bought. Text only, structure and behaviour only.
Limits of the method: adb sends the stylus at a **constant pressure**, so pressure / Variable-vs-Fixed could not
be judged; adb sends **one pointer only**, so pinch zoom and 2/3/4-finger gestures were not tested; the S Pen
side button was not tested.

### A new note
- Opens on grid paper. A **large grey title** sits above the first page, on the grey margin, and is an editable
  field (default text = date + "Note" + time). Typing there renames the note; the library card follows at once.
- At the bottom of an empty first page: a faint row of shortcuts: Rule, Grid, Dots | Whiteboard, Record,
  Import, Scan, Templates. They disappear once the page has content.
- Undo history is per visit: after leaving the note and coming back, Undo starts greyed out.

### Writing (pen, calligraphy, pencil)
- 3 width presets out of 12 steps (pencil: 8 steps). Calligraphy draws a thin/thick line that depends on the
  stroke direction (flat nib). Pencil is grey, thin and textured.
- **Style popover**, behaviour: picking Variable / Fixed / Dashed / Dotted **closes the popover at once**.
  The **effects are toggles**: tapping Rainbow or Glitter keeps the popover open, puts a round "−" badge on the
  card and colours its label; **both effects can be on together**; tap again to switch one off. The style
  button in the tray changes its icon to show the active style (e.g. a rainbow wave).
- Rainbow on a black pen gives a dark-to-light grey gradient (the effect follows the ink colour).
- A round icon button beside the stabilization slider showed no visible change when tapped.
- **Colour slots**: long-press a slot → a one-item menu "Delete". `+` opens the same "Colors" popover; the
  colour-wheel button turns the popover into a custom picker: back arrow, HEX field, preview square, ✓, a
  saturation/brightness square and a hue bar.

### Straight lines and shape detection (draw, then keep the pen still)
- A wobbly line + hold → a perfectly straight line (stays the pen's colour, drawn a little thinner).
- A rough circle / triangle / square + hold → a clean circle / triangle / square. It must be drawn densely:
  a sparse stroke became a wrong shape (a "V" or a curve).
- The new shape is **selected right away**: blue outline, a blue handle on each vertex (circle: 4 handles at
  top / bottom / left / right), and a round **rotate button below** it. Dragging a corner handle resizes
  (a square stays square). Only the newest shape keeps its handles.
- A **finger tap on a shape** selects it again and opens a **horizontal floating menu above it**:
  Fill, Stroke, Text, Duplicate, Cut, Copy, Delete, `⋮`.
  - Fill: colour grid (+ recent row) and a "No fill" button.
  - Stroke: "Width: 3" slider, 3 line styles (solid / dashed / dotted), colours (wheel button), "No stroke".
  - `⋮`: Lock, Save as Sticker, Mirror horizontally, Mirror vertically.

### Highlighter and eraser
- Highlighter tray: 3 colours + `+`, 3 widths ordered **wide → narrow**, style button (Variable / Fixed /
  Dashed / Dotted + stabilization, **no effects**). Round caps, see-through.
- **Highlighter is drawn under the ink**: highlighting over existing handwriting leaves the ink on top, dark.
- Eraser tray: 3 sizes, chips **Whole** / **Partial**.
  - Partial cut a small gap out of a stroke; both pieces stay.
  - Whole removed the whole stroke it touched.
  - **Highlighter first**: touching a spot where a highlight lies over ink removed only the highlight.
  - With the owner's settings the eraser stayed selected after erasing (no auto-return seen).

### Lasso / selection
- Box draws a rectangle, Free a loop. Ink inside gets a **blue halo** and a **dashed blue box** with 4 corner
  handles and a rotate button under the box.
- **Tap inside the selection → a vertical menu beside it**: Style, Copy, Cut, Duplicate, Deselect, Delete
  (red), More `>`. More opens a **second menu to its side**: Convert to Math, Convert to Text, Save as
  Sticker, Mirror horizontally, Mirror vertically, Send to front, Send to back, Send forward, Send backward.
- Style (for ink): "Width" slider, 4 line styles (fixed, variable, dashed, dotted), "Colors" with eyedropper
  and wheel, recent row, palette pages. Changes apply live and the popover stays open; the chosen colour
  goes into the recent row.
- Drag inside the box = move (any open popover closes). Corner handle = **proportional** resize, the line
  width scales too. Rotate button = **free rotation**, the box turns with the content.
- Duplicate: the copy lands slightly down-right of the original and becomes the selection.
- **Long-press on empty page (select tool) → menu "Paste" / "Paste Image"**. Paste puts the copy with its corner
  at the pressed point, selected. A plain tap on empty page with the select tool also opened this menu.
- **Convert to Text** on handwriting ("HI R" written in block letters) replaced the ink at once with typed text
  "HIR" in a text box at the same place — no confirmation, no preview. On a scribble with no letters it did
  nothing.

### Text
- Text tool + tap on the page → a text box at that point and the keyboard. A **formatting strip** runs along
  the bottom, above the keyboard: colour dot | paragraph style button ("Body") | B, I, U, `^` (more: strike,
  superscript, subscript), link | checklist, bullets, numbers, quote, code block | alignment, line spacing |
  indent +, indent − | text highlighter | "add favourite font".
- Style button → popover with 6 chips (Large Title, Heading 1, Heading 2, Heading 3, Body, Caption), then a font
  dropdown (Inter) and a size dropdown (14.0). Heading 1 = large and bold.
- With the text tool active, tapping somewhere else starts a new box there ("tap anywhere").
- A text box is selected with the lasso (not with a tap of the select tool): dashed box with 4 corner handles.
  Corner-dragging a text box gave an unclear result in this test (layout of the text changed); not settled.

### Stickers, GIF, sticky notes, images
- **Stickers** (Media `+` → Add Sticker): a floating card with a drag bar, `×`, title; a row of category icons
  (All, Recents, My Stickers, Favorites, then packs: Everyday 50, Back to School Basics, Halloween, STEM…);
  below, sections (Recents, My Stickers, each pack) with one row of stickers and `>` to see all.
  Tapping a sticker drops it in view, selected; **the card stays open** for more.
- **GIF** (Media `+` → Giphy): card "GIF" with `×`, a search field, a 3-column grid of moving previews, a
  "powered by" line. A tapped GIF is inserted large and selected; it keeps moving on the page.
- Ink written before stays **on top of** stickers and GIFs; writing over them does not select them.
- Sticker menu (tap): Copy, Cut, Duplicate, Deselect, Delete, More → Mirror ×2, Send to front / back,
  Send forward / backward. GIF / image menu: **Crop**, Copy, Cut, Duplicate, **Lock**, Delete, More.
- **Sticky notes** (Stickies tool): the side card picks colour + paper style; tapping a paper card drops a big
  square sticky in the middle of the view; the card stays open. The sticky is **opaque and above the page
  ink**. **Ink written on a sticky belongs to it**: dragging the sticky moved the writing with it. Sticky
  menu: Style, Copy, Cut, Duplicate, Lock, Delete, More.

### Ruler, review tape, laser, zoom (behind `>`)
- Choosing a tool from `>` puts it in the **last slot of the main pill** (where Text was) and swaps back.
- **Ruler**: a translucent band across the whole width with ticks and numbers on both edges and a round
  angle dial ("0°") in the middle. Pen strokes drawn near an edge snap to it as a straight line, with a small
  marker at the line end. Tap the ruler slot again to hide it.
- **Review (tape)**: drawing with it lays a rounded, striped, opaque band over the page. Tap the band =
  reveal what is under it (a faint outline stays); tap again = cover.
- **Laser**: a soft glowing line that fades away after about two seconds; nothing is saved.
- **Zoom**: the lower ~40 % of the screen becomes a magnified writing area; on the page a small blue frame
  shows the zoomed spot (with a resize grip), the rest of the page is dimmed. A small floating bar: move
  handle, back, forward, new line, `×`; a handle at the bottom edge sets the auto-advance area.

### Recording
- Record (from `>`): the slot becomes a red stop button with the running time under it. Writing during the
  recording is linked to its time.
- After stopping: a **player row attaches under the pill**: back 10 s, forward 10 s, elapsed, timeline,
  total, `⋮`. The slot becomes Play / Pause.
- While playing, **ink written during the recording is grey until the playback reaches it**, then shows in
  full colour. **Tapping that ink jumps the playback** to when it was written.
- `⋮` → "Recordings" card: one row per recording (play, name "Recording 1", length + date, scissors = trim,
  delete), "Playback speed" chips 1x / 1.5x / 2x.
  - Trim: a card with the name, a range bar with a handle at each end, start / "kept" / end times,
    a preview play button, Cancel / Save (Save greyed until something changes).
  - Delete: no dialog; the row turns into "Recording deleted · Undo".
- After stopping, a bottom banner appeared: "Finish my notes · Beta · Try now · ×" (AI feature, not opened).

### Pages
- Pages panel (rail): the bookmark ribbon on a thumbnail toggles; the **Bookmarks** chip then lists only that
  page. Page `⋯` → Add page added a page after it ("1 of 3"). **Outline** chip lists the note's headings with
  their page ("p. 1").
- The page counter chip appears while scrolling and fades out afterwards.
- One-finger drag scrolls (with pen tools); a new page is added by itself once the last one is written on.

### What they have that we don't have yet (vs. NotePro on this branch)
Checked against the current code (MainActivity, NoteCanvasView, Items, Shapes, PagesPanel, Popovers).
1. ✅ *(text boxes with paragraph styles, size scale, colour and bold — 2026-12-12; no lists / alignment yet)* **Text tool** — ours is still "coming soon". Theirs: tap-anywhere text boxes, the bottom formatting strip,
   paragraph styles (titles / headings / body / caption), fonts and sizes, lists, checklists, alignment.
2. ✅ *(built)* **Convert handwriting to text** (and to math) from the selection menu.
3. **Audio recording** with the player row, grey-until-played ink, tap-ink-to-seek, speed, trim, list, delete.
4. **Ruler, review tape, laser pointer, zoom writing area** — none exist in NotePro.
5. ✅ *(built; paste at the tapped corner, lasso tap → paste, 2026-12-12)* **Copy / Cut / Paste** between places (long-press empty page → Paste). We only have Duplicate.
6. ✅ *(built)* **Layer order** (send to front / back / forward / backward) and **Mirror** for selections, shapes, stickers.
7. ✅ *(lock and save as sticker built — stickers kept as ink since 2026-12-12; crop not yet)* **Lock** an object, **Crop** an image, **Save as sticker** (a "My Stickers" section).
8. **Shape fill and stroke styles** on a selected shape (fill colour / no fill, line width, dashed / dotted,
   no stroke) and the shapes' horizontal floating menu.
9. **Sticker library with packs** (we have our own emoji stickers in 4 topics) and **GIF search**.
10. ✅ *(built)* **Sticky notes that carry their own ink** and sit above the page ink; sticky paper styles (rule / grid / dots
    in several spacings). Ours are coloured cards with typed text, under the ink.
11. ✅ *(built)* **Highlighter drawn under the ink**, and the eraser removing highlighter before ink (as far as our code
    shows, ours draws strokes in the order they were made).
12. **Effects that combine** (rainbow and glitter together); ours is one effect at a time.
13. ✅ *(2026-12-12)* **Second tap on the selected tool toggles the tray**; ours only re-opens a collapsed bar.
14. **Outline** filter in the pages panel (headings list) — depends on the text tool.
15. **Editable big title above the first page** and the faint empty-page shortcut row.
Already comparable in NotePro: pen / fountain / pencil / highlighter with 3 widths and colour slots,
dashed / dotted / rainbow / glitter / stabilization, whole / partial eraser, shape snapping with handles and
rotation, lasso (free) with move / resize / rotate / recolour / duplicate / delete, pictures and stickers,
pages panel with bookmarks and per-page menu, undo / redo.

## Sources
- https://intercom.help/notability/en-us/articles/16299999-getting-started-with-notability-on-android
- https://intercom.help/notability/en-us/articles/16300068-customize-your-toolbox
- https://intercom.help/notability/en-us/articles/16300155-custom-colors
- https://intercom.help/notability/en-us/articles/16300189-eraser
- https://intercom.help/notability/en-us/articles/16300200-highlighter
- https://intercom.help/notability/en-us/articles/16300226-content-manager-and-bulk-actions
- https://intercom.help/notability/en-us/articles/16300085-options-menu
- https://intercom.help/notability/en-us/articles/16300003-notability-home-screen
- https://intercom.help/notability/en-us/articles/16300020-organize-notes-with-folders
- https://intercom.help/notability/en-us/articles/16300123-android-settings
- https://intercom.help/notability/en-us/articles/16300218-settings-appearances-tools-gestures
- https://intercom.help/notability/en-us/articles/16300179-custom-templates-and-note-background
- Round 2 videos: PnxSt0qp9jY (templates & covers, Android, 2026-10-13), qR1sX1NZgTU (sharing,
  Android, 2026-10-03), ZMhonHZKXi8 (audio & AI, Android, 2026-08-29), NJ11QBaUnno (import/export,
  Android, 2026-08-22), FOz49uern98 ("Notability 16 Review", Paperless X, 2026-08-12).
- YouTube videos (reviewed 2026-11-27, see "YouTube review"):
  - V_oJ_B2QMuQ "Notability for Android – 18 Powerful Features" (2 weeks old)
  - mFt-QNU8pk0 "How to take notes on Android using Notability"
  - vV9fo-6cFT4 "How to organize notes on Android with Notability"
  - YJNQ54Plnbs "Notability Beginner Guide 2026"
  - PgkbJ6Y41Ro "How to Customize and Hide Tools in Notability"
- Round 3 videos (2026-11-28): mUyzQaxaEvE, YQIVLVWuOFU, DGu_1LlPhM4, 7iTtWkYrpJQ, mnSwh6rOLm8.
- Round 4 (2026-12-07): hands-on review of Notability for Android 1.14.10 on the owner's tablet over adb.
- Round 5 (2026-12-07): hands-on test inside one new note ("בדיקה") on the owner's tablet over adb.
