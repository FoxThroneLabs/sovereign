# Sovereign

**Your phone, your rules.**

Sovereign is an Android app — not a PC program, not something you flash in
recovery, and not an exploit. Your bootloader still has to be unlockable;
it does not root locked phones.

You install it on the phone like any other app. From there it does two jobs:

1. **Rooting:** it patches your boot image using a forked Magisk engine
   (same method as Magisk, disclosed openly in this repo) and helps you
   flash that patched image.
2. **After root:** it's a toolkit — module manager, root permission
   management, backups, and system tools in one place, instead of
   juggling five different apps.

## Why this exists

After rooting my own Pixel 7 I was bouncing between a pile of separate
tools to manage everything, and I wanted it in one app. I'm one guy, not
a company — I direct the project and AI helps me build it, which I've
never hidden.

## Status — read this before you flash anything

- **Tested on one phone:** my Pixel 7, on its current Android build.
  Another Pixel 7 on a different build/patch level has a different boot
  image. Other phones are untested until people test them and report back.
- **The forked Magisk engine is temporary.** Our own root method is the
  goal; until it's stable, the fork is disclosed here rather than hidden.
- **One channel** — there is no separate beta anymore. The latest public
  build is always on the releases page:
  https://github.com/FoxThroneLabs/sovereign-releases/releases
- Rooting always carries risk. Back up first. If you don't know what a
  boot image is yet, learn that before using this.

## Community

- Discord: https://discord.gg/aVzGAb6dW9
- Reddit: https://www.reddit.com/r/FoxThroneLabs/

## Contributing

Contributions are welcome — see CONTRIBUTING.md. Short version: fork,
start small, open a pull request. Every contribution is audited before
merge, and anything flagged is skipped, even if it might be a false
positive. We're not taking chances with people's rooted phones.

## License

Sovereign is free software under the **GNU General Public License v3.0**
— see LICENSE. The Sovereign name, the nine-tailed fox logo, and
"Your phone, your rules." are trademarks of FoxThrone Labs and are not
covered by the GPL. Third-party code (the Magisk fork) keeps its own
GPL-3.0 terms and source duties — see NOTICE.

Built with 🦊 by FoxThrone Labs.
