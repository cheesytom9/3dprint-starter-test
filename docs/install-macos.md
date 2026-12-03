# Install on macOS

Step-by-step setup for macOS (Intel or Apple Silicon).

## 1 — Install Node.js

Claude Code is distributed as an npm package, so you need Node.

**Recommended via Homebrew:**

```sh
brew install node
```

Verify:

```sh
node --version   # should be v18 or newer
```

If you don't have Homebrew, install it first from <https://brew.sh/>.

## 2 — Install Claude Code (CLI)

```sh
npm install -g @anthropic-ai/claude-code
```

First-time login (opens a browser):

```sh
claude login
```

Sanity-check it works:

```sh
cd ~                 # any directory
claude               # opens the interactive REPL
```

Type `/exit` (or Ctrl-C twice) to leave.

If `npm install -g` complains about permissions, use `sudo` or fix npm's prefix
to a user-owned directory (`npm config set prefix ~/.npm-global`, then add
`~/.npm-global/bin` to your `PATH`).

## 3 — Install VS Code + the Claude Code extension

1. Download VS Code: <https://code.visualstudio.com/>
2. Open VS Code → Extensions sidebar (⇧⌘X).
3. Search **"Claude Code"** (publisher: Anthropic).
4. Click **Install**.

To use it: open any folder in VS Code, then hit **⌘ + Esc** (Cmd-Escape) — a
Claude Code panel opens inside the editor. It inherits your terminal login.

The first time, it may ask you to "trust" the workspace — that lets Claude
read/edit files in the project.

## 4 — Install OpenSCAD

Download from <https://openscad.org/downloads.html> and drag the app into
`/Applications`.

Verify the binary path — on macOS the installer puts it inside the .app bundle.
For OpenSCAD 2021.01 the path is:

```
/Applications/OpenSCAD-2021.01.app/Contents/MacOS/OpenSCAD
```

For a newer version, adjust accordingly. **Open the [`Makefile`](../Makefile) and
update the `OPENSCAD` line at the top if your path is different.**

> Why the full path: the Homebrew symlink (`/usr/local/bin/openscad`) often gets
> blocked by macOS Gatekeeper. Going via the app bundle avoids the
> "openscad cannot be opened" dialog every time.

## 5 — Install your printer's slicer

The slicer turns the `.stl` / `.3mf` mesh files Claude Code produces into
printer instructions and sends them to the printer. Install the one that
matches your printer:

- **Bambu Lab (X1C, P1S, …)** — Bambu Studio: download from
  <https://bambulab.com/en/download/studio> → install → log in → add your
  Bambu Lab printer → calibrate.
- **Elegoo Centauri Carbon 2** — ElegooSlicer: download it from Elegoo's
  website (elegoo.com) → install → add the *Centauri Carbon 2* printer profile
  → connect the printer over your network. If you have the CANVAS multi-color
  unit, ElegooSlicer is also where you assign filaments to its four slots.
  OrcaSlicer works too if you prefer it (ElegooSlicer is based on it).

## Done — back to the main flow

That's everything you need installed. Head back to the
[main README → *Clone this repo*](../README.md#clone-this-repo) section to
grab the project and verify the toolchain end-to-end.
