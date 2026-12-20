<div align="center">

# Adv Notes AI

**A handwriting notebook for Android tablets and the S Pen, with an AI lasso that marks your work.**

Circle a question and the answer appears in handwriting. Circle your own answer and get a ✓, a ★ or a red circle.<br>
Themes with a landscape behind your pages, tabs, split view, a Google Drive backup and circuit stickers that snap together.

![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white)
![S Pen](https://img.shields.io/badge/made%20for-S%20Pen-1428A0)
![License](https://img.shields.io/badge/license-MIT-blue)

<img src="docs/readme/demo.gif" width="900" alt="The AI lasso: circling working gets a red ring around the mistake, fixing it earns a gold star, and a circuit question gets a worked solution in handwriting">

</div>

## ✨ Highlights

<table>
<tr>
<td width="50%" valign="top">

### 🪄 The AI lasso
Pick the AI lasso from the toolbar and draw it round a question. **Working that's wrong** gets a red ring round the first step that goes wrong, and nothing more, so you still get to fix it yourself. **Working that's right** earns a gold star and a burst of confetti. **A question you haven't tried** gets a worked solution written underneath it in handwriting. Then the lasso hands you back the pen you were using.

</td>
<td width="50%"><img src="docs/readme/ai_lasso.gif" alt="The AI lasso picked from the toolbar: a red ring round a wrong answer, a gold star once it is fixed, and a solution written under a new question"></td>
</tr>
<tr>
<td width="50%"><img src="docs/readme/themes.gif" alt="The same page of notes shown in every theme, from Ocean and Forest to Desert and Berry"></td>
<td width="50%" valign="top">

### 🌲 Themes with scenery
Fourteen themes, each with its own landscape behind your pages and along your notebook tabs: forests, mountains, dunes, falling blossom, waves. The sun turns into a moon and stars after six in the evening. It's drawn once and reused, so scrolling stays smooth, and it can be turned off.

</td>
</tr>
<tr>
<td width="50%" valign="top">

### 🗂️ Tabs, split view and folders
Open notebooks sit as tabs, like dividers in a ring binder; drag one aside to work in two side by side, and drag questions from one into the other. Folders go 15 deep, and notebooks and folders can be shown as pictures or as a list with their full names. A page manager lets you reorder, rotate and lock pages.

</td>
<td width="50%"><img src="docs/readme/tabs.gif" alt="Folders in list view, a past paper and an attempt opened as tabs, the paper dragged into split view, and the question lassoed across into the notes"></td>
</tr>
<tr>
<td width="50%"><img src="docs/readme/palettes.gif" alt="Writing notes, then switching palettes from the toolbar and writing in the new colours"></td>
<td width="50%" valign="top">

### 🎨 Five colours, seventeen palettes
Five colours beside the pen, five beside the highlighter. Tap the one in use to fine-tune it; keep extra colours in the picker; swap all five at once with a palette (Blueprint, Autumn, Neon, Pastel, Resistor bands, …) or keep your own.

</td>
</tr>
<tr>
<td width="50%" valign="top">

### ⚡ Circuit stickers that snap
37 parts drawn to one scale: resistors, capacitors, inductors, sources, meters, diodes, transistors, an op-amp, a transformer and all seven logic gates. Tap a part's free end to add the next one, pull the pen to turn a corner, and a wire closes the loop. The ends click together, parts stay one piece when you move, turn or erase them, and anything you draw can be saved as a sticker of your own.

</td>
<td width="50%"><img src="docs/readme/stickers.gif" alt="An RLC circuit built from stickers: each part picked and placed, snapping onto the last, and a wire closing the loop"></td>
</tr>
</table>

### 📥 Bring your notes, keep them safe
- **StarNote import:** single `.note` files or a whole backup, with your folders, handwriting that stays editable, shapes, typed text, pictures, tables, PDFs and papers.
- Also imports PDFs, images, Samsung Notes and Xournal++.
- **Google Drive backup:** only what changed goes up, an interrupted backup carries on where it stopped, it keeps going in the background, and it never deletes anything on the tablet. *Restore* brings everything back on a new device.

### 🧰 And everything from Adv Notes
A scientific calculator (fx-991CEX feature set), a PDF reader, AI chat, handwriting to text, search inside handwriting, a timetable with exam reminders, class recordings, linked pages, practice tests and Python on the device. See [everything else](#everything-else) below.

## 🙏 Built on

This is a fork of **[moondotgz/adv-notes](https://github.com/moondotgz/adv-notes)** (MIT), which did the hard groundwork: the pen engine, the PDF reader, the calculator and the AI plumbing. This fork adds the AI lasso, scenery, the new tabs and toolbar, StarNote import, the Drive backup and circuit stickers.

## Everything else

<details>
<summary>The full feature list</summary>

### Writing and notebooks

**Writing**
- Pressure-sensitive pen (S Pen / any active stylus) with an adjustable pressure curve. Strokes are smoothed, variable-width outlines.
- Highlighter that sits *under* the ink, with an optional "always straight" mode.
- Hold to snap: draw a line or shape and keep the pen still for a moment. It turns into a straight line (snapping to 0°/45°/90°), a circle/ellipse, a rectangle, a triangle or a polygon. You can keep moving a snapped line's end point before lifting.
- Shape tool: line, arrow, rectangle, ellipse, triangle, right triangle, diamond, coordinate axes.
- Eraser: whole-stroke or partial. The S Pen side button (configurable) gives a temporary eraser or lasso, and a pen's eraser end works too.
- Lasso: select ink and text, then move, resize (corner handle), duplicate, recolour, delete or **Solve**.
- Text boxes; undo/redo; pinch to zoom, two fingers to pan, double-tap to fit.
- Palm rejection: in *Auto* mode fingers draw until a pen is seen, after which fingers only scroll and zoom.
- Movable toolbar: hold it and pull it to the top, bottom, left or right edge (icons stay centred). The tools panel can sit left or right of the page: drag or tap its handle.

**Notebooks**
- Paper styles: Plain, Narrow grid (5 mm), Grid (7 mm), Dotted, **Oxford** (7 mm ruling, header band, red margin), College ruled, Wide ruled, Cornell, Isometric. Paper colours: white, cream, mint and dark. You can set the style per notebook or per page.
- Multiple pages, PDF export / share.

**Class recordings.** The 🎤 button in the toolbar records the lesson with the microphone — or picks an audio file from the device. The clip lands on the page as a player card: tap ▶ to listen, tap the progress bar to seek, and the lasso moves, duplicates, copies or deletes it. Recordings live with the notebook and sync to Drive like imported PDFs and images.

**Import from other apps** (library ⇪ button, or *Insert pages from file…* inside a notebook)
- **Samsung Notes** `.sdocx`: handwriting comes in as real, editable strokes with their colour, pen size and pressure, plus shapes and lines (Share → *Samsung Notes file* in Samsung Notes). The format is undocumented; the decoder follows the reverse-engineered descriptions in [bxff/samsung-notes-format](https://github.com/bxff/samsung-notes-format) (MIT) and the format facts documented by [twangodev/sdocx](https://github.com/twangodev/sdocx). Typed text, images and audio are skipped; export to PDF from Samsung Notes if you need those. Pen *types* (fountain pen, brush, pencil texture) become a normal pen.
- **PDF** (also how GoodNotes, Notability, OneNote and Samsung Notes export): every page becomes a page you can write on. Circle printed text with the lasso and *Solve* or *To text* works on it.
- **Images** (PNG/JPEG/WebP; pick several for several pages).
- **Xournal++** `.xopp`: strokes with pressure, highlighter, text and paper style.

Imported PDFs and images sync to Google Drive with the notebook.

<img src="docs/screenshots/paper_styles.png" width="420">

**AI solver (math, physics, chemistry).** Lasso some handwriting or part of an imported worksheet and tap **Solve**. Pick a subject (*Auto* detects it) and *Solve*, *Answer only*, *Check my work* or *Hint*. Physics answers list givens with SI units and carry units through; chemistry answers balance equations and show the mole working. The answer streams in and can be written onto the page next to your work.

**Handwriting to text.** Lasso → **To text**, choose the language (27). Recognition runs on-device from your pen strokes with Google ML Kit Digital Ink (works offline after a one-time model download per language), or through your AI provider (auto-detects the language and also reads printed text). Then replace the ink with typed text, keep both, or copy.

**Tools side panel** (▦ in the editor): small apps next to your notes. On tablets they sit beside the page (drag the divider to resize); on phones they open over the bottom half. Several can stay open as tabs.
- **Scientific calculator.** The C++ engine of [moondotgz/casio](https://github.com/moondotgz/casio) (fx-991CEX feature set), compiled for Android through a small Qt-compatibility layer; the engine's own test suite passes unchanged. Exact fractions, √ and π, ∫, d/dx, Σ/Π, 47 constants, 40 unit conversions, STO/RCL variables, complex and base-N modes, polynomial and linear-system solvers, and statistics with 7 regressions. Long-press any result to write it on the page.
- **PDF reader** (pdf.js): a library of your PDFs, table of contents from the document outline, bookmarks named after their section, full-text search, remembered position, *Cite this page* into your notes, and *Summarise / Explain / Ask about this page* with AI.
- **AI chat** for everything else: explanations, essays, translation, quizzes, flashcards. It can look at your lasso selection or the visible page, and conversations are kept.
- **Build your own:** web tools are a folder with `manifest.json` + HTML/JS, installed from a `.zip` in *Settings → Tools*; most web apps port without changes. Native tools are a Kotlin interface. See **[docs/TOOLS.md](docs/TOOLS.md)** and the example in [`docs/tool-template`](docs/tool-template).

<p>
<img src="docs/screenshots/13_calculator.png" width="300">
<img src="docs/screenshots/17_solver_subjects.png" width="300">
<img src="docs/screenshots/11_imported_samsung_notes.png" width="300">
</p>
<img src="docs/screenshots/pdf_reader.png" width="900">

| Provider | Notes |
|---|---|
| OpenAI (API key) | Chat Completions with image input. Default `gpt-5`. |
| ChatGPT subscription (**unofficial**) | signs in as the open-source Codex CLI (same OAuth client and headers) and uses the Codex backend.|
| Claude Code subscription (**unofficial**) | signs in as the Claude Code CLI (same OAuth client and headers) and uses its backend to bill a Claude Pro/Max/Team plan. |
| Anthropic (API key) | Messages API, default `claude-opus-5-5`, with server-side refusal fallback enabled for models that support it. |
| OpenRouter | Any vision model. |
| Custom OpenAI-compatible | LM Studio, Ollama, llama.cpp server, vLLM, LiteLLM… (base URL + optional key) |
| Custom Anthropic-compatible | Any `/v1/messages` server. |
| On-device (llama.cpp) | Runs a vision model fully offline through llama.cpp + libmtmd (JNI, arm64). Search Hugging Face from Settings (trending vision models, or any GGUF repo), pick the quantisation and vision projector (mmproj), and download, with a warning when it won't fit in the device's RAM; an optional Hugging Face token unlocks gated models. Or import your own GGUF + mmproj files. |

Each provider has a ↻ button that loads its model list, plus a *Test connection* button. API keys and tokens are stored in EncryptedSharedPreferences (Android Keystore).

**Google Drive backup.** Everything goes to an "Adv Notes backup" folder in your Drive, using the narrow `drive.file` scope: notebooks, their PDFs and pictures, folders, stickers, colours and settings. Only what changed is uploaded, an interrupted backup carries on where it stopped, and a backup never deletes anything on the device. *Restore* brings it all back on a new tablet.


### Study features (2.0)

- **Timetable everywhere.** The Timetable tool from the store (lesson times, subjects, rooms, exams and homework) also drives the app:
  - opening the app during a lesson offers that subject's notebook: continue, or start a page titled with the subject and date;
  - a notification the evening before and the morning of exams and homework;
  - a home-screen **widget** with the current lesson, a live countdown to the bell, when you're free and the next exam.
- **Homework from handwriting.** Lasso a note like "hw: ex. 4–7 p. 52" → *Add to timetable*: the AI reads it and files it for the next lesson of that subject (or the date you wrote).
- **Practice tests** (tool): the AI writes a test from this page, the last pages or the notebook, aimed at your next exam. It goes on a new page, you answer by hand, and *Mark my answers* grades the page against its answer key.
- **Search handwriting.** The library search finds typed text in all pages and, with *Search handwriting* on, handwriting and imported PDFs: the AI reads each page once (and again only when it changes).
- **Check math as I write** (off by default): when you pause, the lines of working around your last stroke are checked step by step (the AI with Python/sympy), and faint ✓ / ✗ appear next to them.
- **Sketch → graph.** Lasso a hand-drawn graph with its function → *Make a graph*: the AI reads it, Python plots it with matplotlib, and the picture is placed next to your sketch.
- **Linked pages.** Lasso something → *Link to page…* puts a 🔗 chip that opens another page (in any notebook); the 🔗 button in the top bar lists links on the page and the pages that link to it.

All of these can be turned off in *Settings → Study* (or by turning off AI features).

### AI tools (MCP and Python)

The solver and the AI chat can call tools instead of working things out by hand (OpenAI-compatible, Anthropic, ChatGPT and Claude sign-ins):

- **Python on the device**: a built-in tool server running Pyodide (CPython in WebAssembly) in a hidden WebView, with numpy, sympy, scipy, pandas and matplotlib loaded on import. Plots come back as images. The runtime downloads once (~15 MB core) and then works offline.
- **Remote MCP servers** over Streamable HTTP, added from a curated list (`mcp/index.json` in the tools repo: DeepWiki, Context7, Hugging Face, AWS Knowledge, Microsoft Learn, GitHub, …) or by URL, with an optional bearer token.
- **Developer mode** (Settings → About): logs of AI requests, tool calls, MCP traffic and Python, a Python console, an MCP inspector to list and call tools, and the code/output behind every tool chip in the chat and solver.

### Appearance

Settings → Appearance: light, dark or system theme; your wallpaper colours, a preset or any custom colour; editor themes (Monokai, Dracula, Rosé Pine, Nord, Gruvbox, Catppuccin, Solarized, Tokyo Night, One Dark); and a choice of fonts (system, serif, and the bundled Nunito, Lora, Atkinson Hyperlegible, Lexend, Caveat and JetBrains Mono, all under the SIL Open Font License, see `app/src/main/assets/licenses/fonts`).

### Languages

English and Brazilian Portuguese (machine-translated). Pick one under **Settings → Language**; it follows the phone's language by default. Adding a language is a single JSON file, see [docs/TRANSLATING.md](docs/TRANSLATING.md).


</details>

## Building

Requirements: JDK 17+, Android SDK 35, and for the on-device runner NDK `27.2.12479018` + CMake `3.22.1`.

```bash
git clone --recursive <repo>      # llama.cpp and the casio calculator engine are submodules
./gradlew assembleRelease         # app/build/outputs/apk/release/app-release.apk
```

- Without the submodule, or with `advnotes.llama=false` in `gradle.properties`, the app builds without the native runner (faster, smaller). The on-device option then shows as unavailable.
- The release build is signed with the debug key so it installs directly. Add your own signing config before publishing.
- CI (`.github/workflows/build.yml`) runs the unit tests and uploads the release APK as an artifact on every push.

## Tests

```bash
./gradlew :app:testDebugUnitTest
```

- `InkLogicTest`: shape recognition, partial eraser, lasso hit-testing, JSON round-trip.
- `ImportTest`: Samsung Notes and Xournal++ import on real sample files, format detection.
- `HandwritingTest`: line grouping for recognition, subject prompts.
- `CalculatorEngineTest`: the C++ calculator engine through the real JNI bridge (built for the host by the `buildHostCasio` task; needs `g++`).
- `RenderSnapshots` / `UiSnapshots`: Robolectric (native graphics) runs that drive the real UI with simulated S Pen events (pressure, side button, hold-to-snap, lasso), open the tools panel and use the calculator, and write screenshots to `app/build/snapshots/`.

The calculator engine's own suite also runs against the compatibility layer on a desktop: `g++ -std=c++20 -Iapp/src/main/cpp/casio_shim -Iapp/src/main/cpp/casio/src -Iapp/src/main/cpp/casio/src/core app/src/main/cpp/casio/src/core/*.cpp app/src/main/cpp/casio/tests/test_core.cpp && ./a.out` (124/124 pass).

## Project layout

```
app/src/main/java/com/advnotes/app/
  ink/      InkCanvasView (input, tools, viewport), StrokeRenderer, PaperRenderer, Shapes, Geometry
  editor/   EditorScreen + EditorViewModel (undo/redo, pages, AI sheet)
  ai/       provider clients (SSE streaming), ChatGPT / Claude Code OAuth, llama.cpp bridge, model downloads
  sync/     Google Drive backup and restore + WorkManager job
  importer/ PDF, image, StarNote (.note), Samsung Notes (.sdocx) and Xournal++ (.xopp) import
  tools/    side panel, tool framework (native + web tools, JS bridge), calculator, AI chat
  data/     JSON notebook storage, settings / encrypted secrets
  ui/       library, settings, theme
app/src/main/assets/tools/   bundled web tools (PDF reader with pdf.js) and the AdvNotes JS API
app/src/main/cpp/
  llama_jni.cpp           on-device LLM bridge (llama.cpp submodule)
  casio/                  calculator engine (moondotgz/casio submodule)
  casio_shim/             Qt-compatibility layer so the engine builds without Qt
  casio_bridge/           JSON API + JNI for the calculator
```

## Third-party code

llama.cpp (MIT), pdf.js (Apache-2.0, bundled in `assets/tools/pdfreader/pdfjs`), Google ML Kit Digital Ink Recognition, and the Samsung Notes format description from bxff/samsung-notes-format (MIT; two of its sample notes are used as test fixtures).
