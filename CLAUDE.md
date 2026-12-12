# NotePro — working notes for Claude

Personal handwriting/notebook app for the owner's **Samsung Galaxy Tab S10 Ultra + S Pen**.
Goal: one app that combines what he likes in Samsung Notes, Notability and GoodNotes.
The owner is a chemistry undergraduate; the app is mainly for lecture notes and study.

## Talking with the owner
- Reply in **Hebrew**. Be direct, no filler. Bottom line first, then the key points.
- He is not a professional Android developer: explain decisions in plain words, not jargon.
- Move in stages; don't dump a whole plan or a huge change at once.
- Hedge when unsure instead of stating guesses as fact.

## Decisions already made (2026-11-27)
- **Native Android (Kotlin, Views)**, not a PWA. A side-by-side test showed native ink is far better.
- Ink engine: **androidx.ink 1.0.0** (`InProgressStrokesView` for low-latency live strokes,
  `CanvasStrokeRenderer` for finished strokes) + `androidx.input:input-motionprediction`.
- Pen only draws; finger/palm touches are ignored (optional "finger draws" toggle).
  S Pen side button (BUTTON_STYLUS_PRIMARY) = stroke eraser.
- UI language: Hebrew, RTL. minSdk 29, target/compile 36, arm64-v8a only.
- **Repo is public.** Never commit secrets: keystore, passwords, tokens, API keys.
- Editor layout (owner, 2026-11-27): floating one-row tool pill at the top centre (tap the selected tool
  again for its style tray); back + title float in the top start corner; action rail (undo/redo/paper/⋯)
  on the **left** screen edge (maybe movable later, not now). S Pen side button stays = eraser while held
  (no radial quick-tools menu). See docs/design-research.md.
- Pace (owner): get to a polished, Notability-like app fast, then improve. Breadth of UI first
  (settings, themes, stickers, clips…), polish later.
- Sync plan (later stage): small metadata in Firebase (free Spark plan), heavy files (PDF, audio)
  in the owner's **Google Drive** — Cloud Storage for Firebase now requires the paid Blaze plan.

## How releases and updates work
- Every push to `main` runs `.github/workflows/release.yml`: builds a **signed** release APK and publishes
  GitHub release `v<run number>` with asset `NotePro.apk`. `versionCode` = workflow run number.
- Signing uses repo secrets `KEYSTORE_B64` (base64 PKCS12, alias `notepro`) and `KEYSTORE_PASSWORD`.
  The key must never change, or installed copies can't update. Without the secrets the workflow only
  does a debug build check and publishes nothing.
- The app checks `releases/latest` on start (`Updater.kt`), shows "עדכון זמין", downloads the APK and
  installs it through PackageInstaller; Android asks the user to confirm.
- So: to ship a change, commit and push to `main`. Make sure it compiles first (`./gradlew assembleDebug`).

## Building in a fresh cloud session
The Android SDK is not preinstalled. Gradle and Java 17+ usually are. Install the SDK once per session:
```bash
export ANDROID_HOME=/opt/android-sdk && mkdir -p $ANDROID_HOME/cmdline-tools && cd /tmp
curl -sO https://dl.google.com/android/repository/commandlinetools-linux-16111833_latest.zip
unzip -q -o commandlinetools-linux-16111833_latest.zip -d $ANDROID_HOME/cmdline-tools
mv $ANDROID_HOME/cmdline-tools/cmdline-tools $ANDROID_HOME/cmdline-tools/latest
yes | $ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager --licenses >/dev/null
$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager "platforms;android-36" "build-tools;36.0.0"
echo "sdk.dir=$ANDROID_HOME" > <repo>/local.properties   # local.properties is git-ignored
```
Then `./gradlew assembleDebug`. Maven Central sometimes answers 429 through the proxy — wait a minute and retry.
A cloud session has no emulator: the owner tests on the tablet, so describe what to check after each release.
Docs-only commits: add `[skip ci]` to the commit message so no empty release is published.

On the owner's Windows PC: JDK 17 and the Android SDK are portable in
`Documents\NotePro-research\buildtools` (`jdk`, `sdk`). Not under %LOCALAPPDATA%: writes there from the
Claude app are virtualized and invisible to other processes. Gradle needs TEMP/TMP pointed at a short path
(`C:\nptmp`) and `JAVA_TOOL_OPTIONS=-Djava.io.tmpdir=C:\nptmp -Djdk.net.unixdomain.tmpdir=C:\nptmp`,
or it fails with "Unable to establish loopback connection".
There is a tablet-sized emulator there too: AVD `NoteProTab` (2960x1848, 320 dpi, Android 36 x86_64).
Build for it with `gradlew assembleDebug -Pemu` (adds the x86_64 ABI; release builds stay arm64-only),
drive it with `adb shell input tap/stylus swipe`, and check screens with `adb exec-out screencap -p`.

## Roadmap (agreed order; adjust with the owner)
1. ~~Writing canvas test~~ — done (pen, pressure, prediction, palm rejection, stroke eraser, undo/redo).
2. ~~Pages~~ — first version done: continuous vertical pages (A4 ratio, world units 1000x1414), finger scroll/fling,
   pinch zoom (0.5x–5x of fit), paper lined/grid/dots/blank, auto-adds a page after the last used one.
   UI follows Notability's *layout* (top bar + tool bar + pages) with our own visual design — never copy
   their icons, colours or branding. Icons are Material Symbols (Apache 2.0) in res/drawable.
3. Tools: highlighter, colors/widths, lasso select + move/resize, undo/redo polish.
4. Organization: subjects → notebooks, local save.
5. PDF import and annotation (lecture slides) — v1 done (2026-12-07): each PDF page becomes a page background.
6. Audio recording synced to ink (Notability's signature feature).
7. Cloud sync across devices.

## Code map
- `MainActivity.kt` — editor screen: floating tool pill + style tray (5 colour slots per tool, full palette
  popover, 3 widths; eraser sizes + Whole/Partial), title, left rail, page counter, ⋮ menu (its toggles write
  to `Prefs`). Optional docked toolbar (`Prefs.dockedToolbar`): a white strip behind pill + title. Autosaves
  3 s after the last change, plus on onPause.
- Toolbar (MainActivity, "floating toolbar (two rows)"): row 1 = pen, fountain pen, pencil, highlighter,
  eraser, lasso, insert, shapes, sticky note | text, collapse chevron.
  Eraser (owner, 2026-12-07): 3 size slots like the pen widths (prefs `eraser.sizes` = steps 1..30, radius 2 dp
  per step, `eraser.sel`); tapping the selected slot opens the size scale and the slot keeps the new size.
  While erasing, and while the S Pen hovers with the eraser tool or the side button, a white dot with a thin
  black outline shows the eraser's size (NoteCanvasView `EraserCursor`). Row 2 = the tool's options: colour slots (tap selected = colour popover,
  long-press = change/remove, + adds up to 6) | 3 width presets (tap selected = width slider) | pen style.
  Per-tool colours/widths live in `InkSettings.kt` and are saved in Prefs (keys `pen.*`, `fountain.*`,
  `pencil.*`, `hl.*`, `pen.type`, `pen.effect`, `pen.stab`, `tool`, `recentColors`).
- `Popovers.kt` — Bubble popover with arrow (`showPopover`; NOT focusable since 2026-12-07: a touch outside closes it
  and still reaches the page, so the S Pen button erases at once; Back closes it via `openPopovers`), colour popover (recent colours, 4 swipeable
  palette pages from `COLOR_PAGES`, eyedropper, custom colour dialog), width slider, pen style popover
  (variable / fixed / dashed / dotted, rainbow / glitter effects, stabilization 0.0–1.0), shared small views.
- `Brushes.kt` — `Families`: every brush family and the 1-byte code stored per stroke in ink.bin
  (low 4 bits kind, high 4 bits stabilization level). Custom families use the ink custom-brush API
  (`@ExperimentalInkCustomBrushApi`): dotted = particle tip, fountain = flat nib at 45°, pencil = pressure
  opacity + noise, rainbow = hue offset by distance, glitter = extra sparkle coat, stabilization =
  `SlidingWindowModel`. Codes 0..3 are the old ones, so old notes load unchanged.
  Highlighter tips (owner's spec, 2026-11-28; `HlTip`, `Families.hlCode`): slanted thin nib with an angle
  −60°..+60° (positive = top leans right; the stock highlighter = −30° and keeps kind 2), straight band
  with square ends, band with round ends, dashes (turn with the line), round dots — all built from the stock highlighter's coat so they keep its
  see-through overlap. Since then ink.bin is v2: the brush code is an int (v1 = one byte, still read).
- `HlStyle.kt` — the highlighter's style popover (tip cards, slant slider, stabilization) and
  `HlTipPreview`; opened from the "~ ⌄" button in the highlighter's options row.
- `Shapes.kt` — draw + rest the pen ~0.4 s = shape snapping (owner's spec, 2026-11-27):
  `ShapeRecognizer` turns the stroke into a line / broken line / circle / ellipse / square / rectangle /
  equilateral, isosceles or right triangle / (isosceles) trapezoid / parallelogram / regular 5–8-gon / free
  polygon, preferring the "perfect" variant when close. Arcs and curves stay freehand. While the pen is
  still down it drags the nearest handle (ellipse axis, rectangle corner, line end ...); circle / square
  snap and their guide lines turn solid. After lifting, the shape keeps handles: drag a handle, drag the
  outline to move, rotate with the ↻ handle; a finger tap on any shape brings its handles back.
  Smart guides (NoteCanvasView "smart guides"): magnet to other shapes' points, align with other strokes'
  edges / centres and the page centre, level / upright / 45° / parallel lines (pink dashed guides).
  Shapes are saved in notes/<id>/shapes.json keyed by stroke index. Shape strokes use
  `Families.exact()` (no input smoothing — it bent the start of perfect circles).
  One-stroke arrows (lessons 2026-12): `ShapeRecognizer.arrow` finds shaft-first and head-first arrows and
  makes a `LineShape` with `head` > 0 (open V head, 28° each side; JSON "line" with a 5th number). The shapes
  tool has a ready "חץ". Thin boxes up to ~12:1 stay rectangles (`refineCorners`, `mergeShortEdges` keeps a
  short side whose neighbours are parallel), a consistent lean = parallelogram, a zigzag never becomes a line.
  Unit tests: `app/src/test/.../ShapeRecognizerTest.kt` (`./gradlew testDebugUnitTest`) — run them after any
  recognizer change.
  Handles and the pen (owner, 2026-12-08, checked in Notability: its pen grabs handles at once): the pen right ON a
  handle dot (≤18 dp: shape handles, ↻, item corners) grabs it at once. Near a handle (18–26 dp), on a shape's
  outline or inside a selected item it writes, and grabs only after resting `GRAB_MS` (300 ms, "pending grab");
  a tap there leaves no dot. A finger grabs at once. The S Pen button (and the eraser tool) always erases, even on a handle.
  Line / arrow tool (lessons round 2): `LineShape` has `kind` (straight / elbow / curved), `startEnd` / `endEnd`
  (`LineEnd`: none, open arrow, filled triangle, circle, diamond; filled marks are traced as shrinking rings,
  so the whole line stays ONE ink stroke) and a middle handle (bends a straight line into a curve; slides the
  elbow).
  The middle handle is free (owner, 2026-12-08; `midU` / `midV` = along / sideways fractions of the length):
  CURVED = a natural cubic spline through start, handle, end (tangent at the handle = (end-start)/2), which matches
  Notability's lopsided arc; ELBOW = its middle
  part goes through it, dragged past the ends it becomes a U. Old "bend" / "f" JSON still loads. Shapes popover → "קו / חץ" panel (prefs `line.kind`, `line.se`, `line.ee`); "צייר קו בעט" sets
  `NoteCanvasView.lineTool`: each pen drag draws one line until another tool is picked. Changing the style
  while a line shows its handles restyles it (`restyleEditedLine`). Every shape has an `id` (JSON "id").
  Connectors (lessons round 3, NoteCanvasView "connectors"): a closed shape showing handles has 4 blue arrows;
  a tap adds a copy on that side joined by a connector (`addConnected`, style = line tool). A `LineShape` with
  `fromId` / `toId` is a connector: `push()` re-routes every connector whose shapes moved (facing sides, bent
  routes become elbows) inside the same undo step; while a handle is dragged they follow live
  (`dragConnBefore`). A line end dropped on a shape attaches to it (`attachEnds`), dragged off comes loose.
  Duplicating gives the copies new ids and re-links copied connectors.
  Selection menu (owner, 2026-12-08, layout like Notability's; `SideMenu.kt`): a column of icon + label rows
  beside the selection (left side first), icons drawn in code (`GlyphDrawable`, own line drawings). Lasso:
  סגנון, העתקה, גזירה, שכפול, (קבוצה), נעילה, ביטול בחירה, מחיקה, עוד ‹ = flyout (save as sticker, mirror copy
  ↔ / ↕, front / back / one layer forward / backward, handwriting → text). One selected item (note, picture,
  sticker, text, formula) gets the same menu (style / edit first, order in עוד). NoteCanvasView acts on
  `targetStrokes` / `targetItems` (lasso selection, else the item; a sticky note with its ink). Layer steps
  (`orderTargets`) move past the next OVERLAPPING thing; ink and items keep separate orders (`Act.Order`).
  "עוד" is the same for every kind of item (save as sticker, mirror copies, layer order; an item is first turned
  into a lasso selection, `promoteItem`). Handles (owner, 2026-12-08): the lasso box has 4 corners (scale, opposite
  corner stays) + 4 side handles (stretch / squash one way: `resizeTo`, `selKx`/`selKy` around `selAx`/`selAy`;
  shapes follow with `Shape.stretched`, a turned ellipse / rectangle that can't stay itself becomes plain ink).
  Items have side handles too (`IDrag.EDGE`, opposite side stays; none on a text box's top / bottom). Side handles
  show only when the side is ≥ 60 dp on screen. The pen moves a lasso selection with any tool (`onSelection` in
  startPen), and grabs at once an item / shape picked on purpose (`itemPicked`: finger tap, duplicate…;
  `shapePicked`: finger tap, shapes tool); a just-placed item or a just-drawn shape keeps the write-unless-rest rule.
  Clipboard (`clipboard`, app-wide, so it pastes into another note; pictures' files are copied over):
  paste = finger long-press on the page → "הדבקה" there, or insert menu → הדבקה (middle of the screen). Groups and locks of strokes live in
  `strokeGroup` / `lockedStrokes` and are saved as `{"t":"meta","i":…,"g":…,"lock":true}` rows in shapes.json;
  items carry `group` / `locked` / `flip`. The lasso picks whole groups (`expandGroups`); locked things can't be
  moved or erased. Saved stickers: `MyStickers` (filesDir/stickers/*.png).
  Stickers (lessons round 5): `STICKERS` strings are emoji, "label:<colour>:<text>" (Hebrew study labels) or
  "num:<colour>:<n>", drawn by `StickerArt`. Picker (MainActivity `stickerPicker`): tabs ★ favourites
  (prefs `stk.fav`), recent (`stk.recent`), mine ("file:<name>", copied into the note's media as a picture),
  topics; it stays open after a tap; long press = multi-select (add all, ☆ favourites, delete mine). Every
  sticker gets its own `freeSpot`, so several never pile up.
  Text boxes and formulas (lessons round 7): `ItemType.TEXT` (paragraph `style` from `TEXT_STYLES`, colour,
  drawn by `TextArt` with FIRSTSTRONG_RTL, height follows the text) — toolbar "טקסט" or insert menu;
  `ItemType.MATH` (LaTeX in `text`, drawn by `MathArt` with JLaTeXMath `ru.noties:jlatexmath-android`) — insert
  menu "נוסחה / כימיה", live preview + quick buttons. `Chem.kt` = our own mhchem-like `\ce{}` (H2O, SO4^2-,
  [Co(NH3)6]^3+, 2H2 + O2 -> 2H2O, <=>, ->[Δ], (aq), hydrates) plus typed Greek → LaTeX; tested in ChemTest.
  Handwriting → text (lessons round 8, `Recognize.kt` `HandwritingReader`): Google ML Kit digital ink
  (`com.google.mlkit:digital-ink-recognition`), Hebrew by default (prefs `hw.lang`, he / en). The model downloads
  once (needs internet), then works offline. Lasso → עוד → "המרת כתב יד לטקסט…": the selection is split into
  lines (`selectionInkLines`), each read on its own, and a dialog shows the reading (alternatives for one line,
  editable) BEFORE anything changes: החלפה (ink → text box in the ink's colour and about its size) or
  הוספה מתחת (keeps the ink). One undo step (`replaceSelectionWithItem`).
- `Items.kt` — page items under the ink: pictures (gallery / camera, copied into notes/<id>/media/,
  ≤2048 px, EXIF-upright), stickers and sticky notes.
  Sticky notes (owner, 2026-12-08, like Notability): toolbar button / insert → `notePanel`: 6 colours + 13 papers
  (`NoteTemplate`: blank, lined / grid / dots × 4 densities, stored in `style`, spacing scales with the note).
  A tap places a 300×300 note, no text box: you write on it. Its ink (`inkOnNote`) moves / resizes / rotates
  (`noteMatrix`, `commitNoteInk`), duplicates and deletes with it. Old notes with typed text keep "עריכה".
  Illustrated stickers: 44 Fluent Emoji 3D PNGs (Microsoft, MIT; assets/stickers/fluent + its LICENSE file),
  keys "asset:fluent/<name>.png", and own washi tapes "art:washi:<n>" drawn by `StickerArt`. Saved in notes/<id>/items.json. On the canvas (NoteCanvasView "page items"): a finger tap
  selects, then drag to move, corners to resize (notes: free w/h; others keep aspect), the ↻ handle to rotate
  (snaps to 15°). Lasso (owner's rule, 2026-11-28): it selects anything it touches even slightly — ink with a
  point inside the loop or crossed by the lasso line, items overlapping it (`lassoPick`) — and moves /
  scales / duplicates / deletes ink and items together as one undo step (`Act.Group`). The "בוחר הכול ▾"
  chip filters what it picks (handwriting, highlighter, shapes, pictures+stickers, sticky notes; saved in
  prefs "lasso.kinds"). Floating menu in MainActivity (edit / colour for
  notes, duplicate, delete). Every change is one `Act.Items` undo step. New items go to a free spot that is
  on screen (`freeSpot`), and the view scrolls to anything placed off screen (`bringIntoView`).
  The shapes tool button (MainActivity `shapesPopover`) places ready perfect shapes with the pen's settings.
- `Ui.kt` — shared UI: `showMenu` (our own RTL popup menu; use it instead of PopupMenu, which lays out
  left-to-right on an English-language device), `pressable` ripple background, `Switch.accent()`,
  `AspectImageView`, `relativeDate`.
  Gotcha: inside `Paint().apply { }` a bare `color` means the Paint's own colour, so never name a colour
  parameter `color` in a custom view (this once drew every colour swatch black).
- `SettingsActivity.kt` / `Prefs.kt` — settings screen (centred 720dp column) and the stored preferences.
- `PaperDialog.kt` — centred template dialog (paper type thumbnails + paper colours, Cancel/Save).
- `Theme.kt` — NotePro's colours and the colour palettes.
- `NoteCanvasView.kt` — pages, view transform (world↔screen), pen vs finger input, whole/partial eraser,
  undo/redo, rendering, page counter callback. Highlighter strokes are drawn in a first pass, under all other
  ink (canvas, moving selection, thumbnails); where a highlight covers ink, the eraser removes the highlight first.
  Per-page picture cache (lessons round 6, PaperLayer "per-page picture cache"): each visible page (plus half
  the gap and a 40-unit side margin) is drawn once into a bitmap at the current zoom and reused while its
  signature (`pageSig`: stroke identities, item fields, paper) is unchanged. A page that changed in the last
  ~260 ms, or a zoom still moving, is drawn directly (pinch stretches the old picture); at most 3 pages,
  ≤14 M pixels each; the next page is prepared when idle (`prefetch`). ⋮ → "גלילה מהירה" switches it off
  (prefs `pageCache`). Benchmark like Notability: `dumpsys gfxinfo com.gever.notepro reset`, scroll, dump.
- `LibraryActivity.kt` — launcher/home: sidebar (All / Recent / Favourites / Unfiled, nested folders with
  colour or emoji, long-press menu), note-card grid with thumbnails and `⋮` menu, search, "+ הערה חדשה".
- `NoteStore.kt` — local storage in filesDir: library.json (folders), notes/<id>/meta.json, ink.bin (own
  binary stroke format), thumb.png, shapes.json, items.json, media/. Brush families live in Brushes.kt.
- Icons: own simple stroke drawings (ic_notes, ic_recent, ic_star, ic_inbox, ic_tune, ic_search, ic_add,
  ic_folder, ic_expand_more, ic_pages, ic_lasso, ic_more_vert) plus a few Material Symbols. App icon:
  adaptive `mipmap-anydpi-v26/ic_launcher.xml` (blue background, tilted ruled page, highlighter stripe,
  handwriting line), own design.
- Round 2 plan and order: docs/design-research.md → "Round 2 build plan".
- `Updater.kt` — GitHub release check + PackageInstaller update flow.
- `PdfPages.kt` — PDF import v1 (2026-12-07). `PdfImport.copyIn` copies the PDF into notes/<id>/media/<uuid>.pdf and
  reads page sizes; `PdfBg` (file, page index, size) per note page, saved in notes/<id>/pdf.json. `PdfBackgrounds`
  renders pages with PdfRenderer on one background thread (LRU 160 MB; width follows the zoom, 2048 px minimum,
  ≤12 M pixels) and calls back to redraw. NoteCanvasView `pdfBg` map: drawn by PaperLayer `drawBackground`
  (fitted to the page width at the top, paper pattern under a landscape slide), part of `pageSig`; page
  insert / duplicate / delete and undo shift it (`Act.Edit` bgBefore/bgAfter); `importPdf` puts the pages after the
  last used page (one undo step). Entry points: editor insert menu "PDF / מצגת הרצאה…", library + ▾ "ייבוא PDF…"
  (new note named after the file; MainActivity gets the uri with `EXTRA_IMPORT_PDF`). Ink and eraser never touch it.
- Fixes from the owner's notes of 2026-12-12 (docs/lessons-he.md §14–15): the pen stops a running fling (`onInput`);
  a page picture is rebuilt only after `CACHE_CALM_MS` (2.5 s) without changes and with the pen up, so writing draws
  pages directly (was 15 % janky frames); a line / open broken line snapped by resting at a corner turns back into ink
  when the pen goes on > 48 dp at > 35° (`leftCorner` / `unsnap` / `freeAfterSnap`), and is recognised again at the
  next rest; sticky-note paper spacing is fixed (`NoteTemplate.BASE_W`); a note placed from the panel stays selected
  and the panel restyles it until the page is touched; sticker multi-select chips sit in their own scrolling row.
- Unified release (2026-12-12, docs/handoff-2026-12-12.md lists everything with code names): stickers saved as ink
  (`saveTargetsAsSticker` / `placeInkSticker`, stickers/<name>.ink + .json beside the preview png); text style popover
  (`textStylePopover`, `PageItem.size` / `bold`, `changeSelectedItem(merge)` = one undo step per slider drag); finger
  double tap (`oneFingerTap`, prefs `doubleTap` lasso / undo / off); `WaveShape` + `ShapeRecognizer.wave` and loose closed
  shapes (cut where the stroke returns to its start); highlighter straightens on rest (`hlStraighten`); reopen at the last
  view (`viewState`, prefs `view.<id>`); paste with the top-left at the tap (`placeClip`), lasso tap on empty → paste;
  `pageEdit` moves items too; `Act.Edit.log` (eraser = removal log, else ascending original indices).
  Design language in Theme.kt (`BG`, `BG_PANEL`, slate `INK` / `ICON`, radii `R_*`, `ELEV_FLOAT`), Heebo font (res/font,
  `Fonts`, `Theme.NotePro` in res/values/themes.xml; text boxes keep the system font), `MenuItem.glyph` / `sub` with more
  `Glyph`s, settings in two panes (categories), docked pages panel (canvas `rightMargin`), library: Home, Notes tabs,
  sort, grid / list, framed cards, round + (long press = more).
- Owner's notes after v28 (2026-12-12): lasso "סגנון" = colour swatches (pen slots + recents, wheel → full
  `ColorPopover`) and the pen width scale (`setSelectionWidthStep`, highlighters follow `HL_WIDTHS`; `replaceSelection(merge)`
  = one undo step per slider drag); a sticky note's corner scales it uniformly, ink and paper lines included
  (`PageItem.size` = the note's template base width, 0 = `BASE_W`), side handles reshape with fixed spacing;
  pressure amount 0..10 for the "משתנה" pen and the fountain pen (prefs `pen.press`, -1 = stock;
  `Families.penCode(…, press)` / `fountainCode`, bits 8..11 = amount+1, `withPressure` swaps the size-by-pressure
  behaviour; slider + `PressurePreview` in the pen style popover).
- Toolbar writing tools use our own drawn icons (`ToolIcon` / `ToolIconDrawable` in SideMenu.kt: ballpoint, fountain pen,
  pencil, chisel highlighter, block eraser, leaning 45°), set in `refresh()`; undo / redo stay auto-mirrored (RTL rule).
- Dashed highlighter dashes stand across the stroke (tip scaleX 0.5 / scaleY 1, gap 0.95). Fountain pen nib slant
  (owner, 2026-12-12): `FountainStylePopover` (HlStyle.kt) from the fountain's "~ ⌄" button, −60..+60 like the slanted
  highlighter (prefs `fountain.angle`, default −45 = the original nib); `Families.fountainCode(press, angle)`, bits 12..17 =
  (angle+90)/5+1, 0 = default; `Families.of` now masks 0x3FFFF.
- Owner's lessons from real note-taking (Hebrew: priorities, shape-recognition bugs, chemistry tools wish list,
  performance target 0% janky frames): docs/lessons-he.md. Read it before planning the next feature.
