# Sovereign

**Your phone, your rules.**

Sovereign is the ultimate root toolkit for Android power users. Root management, system tweaks, kernel controls, and ROM tools — all in one place.

![Sovereign Logo](assets/logo.webp)

## Features

- **Root Manager** — Magisk-style root with isolated virtual spaces
- **Shizuku API** — System-level access without conflicts
- **Battery Guardian** — Per-app battery controls, aggressive doze, wakelock detection
- **Kernel Controls** — CPU/GPU tuning, governors, I/O schedulers
- **Pixel ROM Hub** — Download official Google factory/OTA images directly
- **Module System** — Virtual spaces keep modules from conflicting
- **WebUI Support** — Modules can ship custom HTML interfaces
- **Debloater** — Remove bloatware safely
- **Terminal & Tools** — Built-in terminal, file manager, log viewer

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

Sovereign™, the nine-tailed fox logo, and “Your phone, your rules.” are trademarks of Sovereign Labs.

---
Built with 🦊 by [Sovereign Labs](mailto:teamsovereignlabs@gmail.com)
