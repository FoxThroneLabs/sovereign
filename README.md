# Sovereign

**Your phone, your rules.**

Sovereign is the ultimate root toolkit for Android power users. Root management, system tweaks, kernel controls, and ROM tools — all in one place.

![Sovereign Logo](assets/logo.webp)

## Features

- **Root Manager** — works with [Magisk](https://github.com/topjohnwu/Magisk) (installed separately) today; our own root is in development — see [Root — how it works right now](#root--how-it-works-right-now)
- **Shizuku API** — System-level access without conflicts
- **Battery Guardian** — Per-app battery controls, aggressive doze, wakelock detection
- **Kernel Controls** — CPU/GPU tuning, governors, I/O schedulers
- **Pixel ROM Hub** — Download official Google factory/OTA images directly
- **Module System** — Virtual spaces keep modules from conflicting
- **WebUI Support** — Modules can ship custom HTML interfaces
- **Debloater** — Remove bloatware safely
- **Terminal & Tools** — Built-in terminal, file manager, log viewer

## Root — how it works right now

Sovereign's own systemless root is still **experimental and not yet stable enough to ship.** For now, **Sovereign runs on top of [Magisk](https://github.com/topjohnwu/Magisk), which you install separately.** When root works in Sovereign today, **Magisk is doing the work** — Sovereign only talks to the `su` that Magisk provides.

- Sovereign bundles **no Magisk binary** and copies **no Magisk code.** This repository holds only our integration code — the calls to the `su` you already have.
- Credit for that root belongs to the **Magisk project** (topjohnwu and contributors).
- Our own original root (the Sovereign daemon) continues in development behind the scenes. The goal is Magisk-level reliability — where root apps simply work — with our own code, but **we will not claim that until it is proven on real phones.**

## Battery Guardian Module

**Set it once in the app. Sovereign is built to re-apply it at every boot.**

The Battery Guardian engine ships as a standalone Magisk / KernelSU module. You tune two values in the Sovereign app — the app writes them to a small config file, and the module is designed to apply them automatically on every boot:

- **Doze aggressiveness** — how quickly your phone drops into deep idle
- **Background process limit** — how many apps can linger in the background

Only safe values are used, no system partitions are ever touched, and the settings live in `/sdcard/Sovereign/battery_guardian.conf` so your tuning is easy to inspect, edit, or back up. Disable or remove the module like any other — no harm done.

## Philosophy

We believe you own your phone. Sovereign is:
- **Closed source, honest behavior** — the design is ours; the app always tells you exactly what it did and why
- **Low maintenance** — Built on stable APIs, modular design
- **Quick and painless** — We take the annoying manual parts away

## Status

🚧 **Early development** — UI mockup phase. See `mockup/` for the interactive prototype.

## Support

Love Sovereign? Support development:
- [Patreon](https://patreon.com) — Roadmap influence, early betas
- [GitHub Sponsors](https://github.com/sponsors) — Direct support
- ⭐ Star this repo!

> *Own your phone. Support the revolution.*

## License

Proprietary — closed source. See [LICENSE](LICENSE) for details.

Sovereign™, the nine-tailed fox logo, and “Your phone, your rules.” are trademarks of FoxThrone Labs.

---
Built with 🦊 by [FoxThrone Labs](mailto:teamsovereignlabs@gmail.com)
