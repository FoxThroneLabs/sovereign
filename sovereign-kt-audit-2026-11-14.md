# Sovereign.kt audit — 2026-11-14 ~00:26 EST

Source: file uploaded by Nathanael in main chat (~/workspace/user/files/Sovereign.kt)
- 10,774 lines, 535,592 bytes, SHA-256 b79cf20b2852084082008e40c92308af334aff96593ddb02de7dd0d692e4d5e2
- To confirm the uploaded copy == the A: project copy, on PC: Get-FileHash "A:\AndroidStudioProjects\Sovereign\app\src\main\java\com\sovereign\app\Sovereign.kt" should return the same SHA-256.

## Static structure — CLEAN (no compile-type defects found in this file)
- Braces 2323/2323, parens 6999/6999, brackets 57/57 — all balanced (strings/comments stripped before counting)
- File ends cleanly (SovereignPreview closing brace); 0 U+FFFD replacement chars, 0 NULs
- 124 imports, zero duplicates; 132 top-level declarations, zero duplicate names
- MainActivity class present (line 864); 117 funs, 55 @Composable
- PatchBootScreen (line 10575, the region underlined in his Nov 14 screenshot) is complete and self-contained: all state declared inside; helpers InfoCard (1816), StatusRow (10533), TabHeader (1800), custom Button (208) and Text (220) wrappers all defined in-file. External refs BootImageParser / BootImagePatcher / SovereignPayload are sister files in the same package (project copy verified 2459 files on A:).
- Conclusion: the wall of red in Studio is most consistent with indexing/sync failure (C: at <50 MiB free, then project moved) — NOT with defects in this file. After opening the A: project and syncing, remaining red (if any) needs Studio's actual Problems list, not the scrollbar.

## Real issues — the four Nov 8 findings, ALL still present in this copy
1. **Unroot is stale Magisk-era code** — lines 6857–6866 (also 6601): hunts /data/magisk_backup_* and copies boot.img.gz. Cannot unroot Sovereign's vendor-based root. Decided design (backup Sovereign vendor → stock vendor to other slot → switch slots → reboot) not in the file.
2. **Sage API keys in plain SharedPreferences** — keys read at 9857–9858, written raw on every keystroke at 9918 (claude_api_key) and 9940 (openai_api_key), bypassing the Keystore AES-256 Vault storage. No key has ever been entered, so nothing is exposed; fix before beta.
3. **Local LLM default URL is the emulator address** — line 9859: http://10.0.2.2:1234/v1/chat/completions — unreachable from the real Pixel 7.
4. **AdBlock writes hosts into a Magisk module path** — /data/adb/modules/hosts/system/etc/hosts (lines 2035–2036, with the StevenBlack download block duplicated 6 times across style variants: ~2016, 3758, 4213, …). Sovereign does not mount Magisk modules; needs on-device verification / a Sovereign-native path.

## Warnings (not compile errors)
- 16 `magisk --sqlite` calls (denylist/zygisk/policies at 3814, 4269, 4364, 4597, 4863, 5152, 5793, 5884…): on a Sovereign-rooted phone with no Magisk these screens/queries cannot work as written — consistent with the known foreign-provider/root-provider split, but they will silently fail for Sovereign's own users.
- 14 empty catch blocks in the two exact forms `catch (e: Exception) { }` / `{}` plus 11 printStackTrace — failures get swallowed silently, which hides real errors during testing.
- Heavy duplication across the UI style variants (same denylist-toggle and hosts blocks repeated per style): any fix must be applied in every copy or the styles drift apart.

## Next steps (11 AM session)
1. Open A:\AndroidStudioProjects\Sovereign in Studio, sync, Build → Rebuild; capture Studio's Problems/Build output — that list, not the red scrollbar, is the ground truth for compile errors.
2. Hash-compare the A: Sovereign.kt against the uploaded copy (SHA above).
3. Then work the four findings in queue order, Unroot first.
