# 3D Print Starter — Claude Code + OpenSCAD + Bambu Lab / Elegoo

A starter project for generating parametric 3D-printable models with Claude Code,
authoring them in OpenSCAD, and printing on a Bambu Lab or Elegoo printer.

Tested on the Bambu Lab **X1 Carbon** and **P1S** (both enclosed, AMS-capable).
Also set up for the **Elegoo Centauri Carbon 2** (enclosed, 256 mm³ build
volume, optional four-color CANVAS unit), sliced in ElegooSlicer.

The models themselves are printer-agnostic: OpenSCAD exports plain meshes with
no printer settings baked in. Any printer whose slicer opens `.stl` / `.3mf`
will work — pick your machine in the slicer when you import the file.

This repo is structured so that Claude Code (running in your terminal or VS Code)
already knows how to add new models, build them, and follow project conventions —
the rules live in [`CLAUDE.md`](CLAUDE.md) and Claude reads them automatically.

---

## Install — pick your platform

You'll install five things: Node.js, Claude Code (CLI), VS Code + the Claude
Code extension, OpenSCAD, and your printer's slicer (Bambu Studio or
ElegooSlicer). Skip whichever you already have.

- 🍎 **[macOS install guide →](docs/install-macos.md)**
- 🪟 **[Windows install guide →](docs/install-windows.md)**

Come back here once you've finished the install guide for your platform.

---

## Clone this repo

Open a terminal (Terminal.app on macOS, PowerShell on Windows) and:

```sh
git clone https://github.com/jirihelmich/3dprint-starter.git
cd 3dprint-starter
code .                # opens the folder in VS Code
```

If `code` isn't recognized on macOS, open VS Code, press **⇧⌘P**, run
*"Shell Command: Install 'code' command in PATH"*, then try again.
On Windows, the `code` command is added to PATH by the VS Code installer.

---

## Launch Claude Code inside VS Code

With the project open in VS Code, you have two ways to start Claude:

**Option A — Keyboard shortcut**
- macOS: **⌘ + Esc** (Cmd-Escape)
- Windows: **Ctrl + Esc**

A Claude Code panel slides in inside VS Code, already focused on this folder.

**Option B — From the integrated terminal**

Open VS Code's terminal (**⌃` / Ctrl+`**) and type:

```sh
claude
```

This launches Claude Code in the terminal. The first time you run it in VS
Code, it'll offer to auto-install the Claude Code extension — accept it for
the in-editor panel.

Either way, Claude immediately reads [`CLAUDE.md`](CLAUDE.md) and knows the
project conventions: where models live, how to build them, what units to use,
etc.

---

## Verify the toolchain

Inside Claude (or in your own terminal), build the bundled example model:

```sh
make build/example/example.stl
```

You should get `build/example/example.stl` and `build/example/example.3mf`.
Open the `.3mf` in your slicer (Bambu Studio or ElegooSlicer) — if it shows a small parametric cable clip,
everything is wired up.

> Windows note: if you skipped `make` in the install guide, the equivalent
> command is `& "C:\Program Files\OpenSCAD\openscad.exe" -o build\example\example.stl models\example\example.scad`
> in PowerShell.

---

## Asking Claude to design something new

In the Claude panel, ask:

> *"Design a wall hook for a coiled garden hose with a 30mm tube diameter, two
> screw holes for M4 screws, and a curved profile that won't kink the hose."*

Claude will:

1. Read [`CLAUDE.md`](CLAUDE.md) to learn the project conventions.
2. Create `models/hose-hook/hose-hook.scad`.
3. Run `make build/hose-hook/hose-hook.stl` to verify it compiles.
4. Tell you when it's ready to slice.

You then open the `.3mf` in your slicer and print it.

### Tips for getting good models

- **Give measurements with units** (mm). Say *"the slot is 5.2 mm wide"*, not *"about 5 mm"*.
- **Describe the print orientation** if you have a preference — Claude will design with that in mind.
- **Mention the loads** ("the bracket holds 2 kg") so Claude picks reasonable wall thickness.
- **Ask for a small test print first** if you're unsure: *"export a 10 mm-tall slice of the cradle to verify the fit before printing the whole thing"*.

---

## Android app

[`android/`](android/README.md) holds **Print Customizer**, a native Android app
that designs parts from a text prompt. Describe a part, and Claude designs it as a
parametric model. You then adjust every dimension with sliders, preview it in 3D,
and export an STL (or OpenSCAD source for `models/`) straight from your phone.
It uses your own Claude API key. See [`android/README.md`](android/README.md) to
build and install it.

---

## Repo layout

```
3dprint-starter/
├── README.md              ← This file
├── CLAUDE.md              ← Project conventions (Claude reads this)
├── Makefile               ← Builds models/*.scad → build/*.stl + .3mf
├── docs/
│   ├── install-macos.md   ← Setup for macOS
│   └── install-windows.md ← Setup for Windows
├── android/               ← Android app (Kotlin): design parts with Claude on a phone
├── lib/
│   └── common.scad        ← Shared OpenSCAD utilities (tolerance, rounded_cube, …)
└── models/
    └── example/
        └── example.scad   ← Tiny test model
```

When Claude adds a new model `foo`, it'll create `models/foo/foo.scad`, and
running `make` exports it to `build/foo/foo.stl` and `build/foo/foo.3mf`.

---

## Print settings (X1C / P1S / Centauri Carbon 2 — sensible defaults)

These are starting points for a 0.4 mm nozzle and apply to all three printers.

| Use case | Layer | Infill | Walls | Filament |
|---|---|---|---|---|
| Prototyping fit-check | 0.28 mm | 10–15 % | 2 | PLA |
| Final mechanical part | 0.20 mm | 20–25 % | 3 | PLA / PETG |
| Heat-exposed part (>60 °C) | 0.20 mm | 25 % | 3 | ABS / ASA (see chamber note below) |

For ABS prints requiring supports, the **PLA-as-support-interface** trick gives
the cleanest release: keep ABS as the part body, set the support *interface*
filament to PLA (Support → "Use different filament for support" → pick the PLA
slot). PLA and ABS don't fuse; the supports peel off cleanly. This needs a
multi-filament unit: the AMS on Bambu printers, or the CANVAS unit on the
Centauri Carbon 2 (ElegooSlicer has the same support-filament setting; this
combination hasn't been tested on the Carbon 2 yet).

**Chamber note:** with PLA loaded alongside ABS, don't let the chamber get hot
enough to soften PLA (keep it around 40–45 °C). On the X1C / P1S, crack the
front door. The Centauri Carbon 2 has an automatically controlled vent grille
and chamber fan instead; if PLA starts clogging during ABS prints, open the
door slightly there too.

---

## Useful Claude Code commands

| Command | What it does |
|---|---|
| `/help` | List available commands |
| `/clear` | Clear the conversation |
| `/init` | Generate or update CLAUDE.md based on the current code |
| `/review` | Review a pull request |
| `/exit` | Leave the REPL |

To resume a session from where you left off: `claude --continue`.
