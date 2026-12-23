package com.sovereign.app

import androidx.compose.ui.res.stringResource
// ─────────────────────────────────────────────────────────────────────────────
// Rooting 101 — a beginner's guide, shown in Settings.
//
// A plain-language walkthrough for people new to rooting: what it is, the honest
// risks, what you need, and the high-level steps the Sovereign way (systemless,
// init_boot only). It deliberately contains NO copy-paste flashing commands that
// could brick a device, and NO device-specific image names — the real images are
// built for one exact device + build and are handed out through Sovereign's own
// patch flow, never pasted from a tutorial. The guidance here matches Sovereign's
// safety rules: flash init_boot only, never vbmeta; only ever an image built for
// YOUR exact phone and build.
// ─────────────────────────────────────────────────────────────────────────────

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val TUT_AMBER = Color(0xFFF59E0B)
private val TUT_RED = Color(0xFFF87171)
private val TUT_GREEN = Color(0xFF34D399)

/**
 * Beginner's rooting guide. Drop this one call into any screen's Column
 * (it renders its own InfoCard). Collapsed by default so it never crowds the
 * screen; the whole guide lives behind one tap.
 */
@Composable
fun RootingTutorialCard() {
    InfoCard(stringResource(R.string.lbl_new_to_rooting_start_here)) {
        var open by remember { mutableStateOf(false) }

        Text(
            stringResource(R.string.a_plain_english_walkthrough_what_rooting_actuall) +
                "wrong, and how to do it the Sovereign way without turning your " +
                "phone into a paperweight.",
            color = currentTheme().mutedText,
            fontSize = 13.sp
        )
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.five_short_sections_if_you_only_read_one_read_se) +
                "warnings are the part that keeps phones alive.",
            color = currentTheme().mutedText,
            fontSize = 13.sp
        )
        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip8()
                .clickable { open = !open }
                .padding(vertical = 8.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (open) "v" else ">",
                color = currentTheme().accent,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = if (open) "Hide the guide" else "Read the guide",
                color = currentTheme().bodyText,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
        }

        if (!open) return@InfoCard

        Spacer(Modifier.height(6.dp))

        // 1 ───────────────────────────────────────────────────────────────────
        TutorialSection(
            number = "1",
            title = "What rooting is (in plain words)",
            startExpanded = true
        ) {
            TutText(
                "Your phone ships locked down: there is a top-level account called " +
                    "\"root\" that can change anything, and normally no app — not even " +
                    "you — can use it. Rooting is giving YOU that account, on your own " +
                    "phone, on purpose."
            )
            TutText(
                "Two words worth keeping separate: unlocking the BOOTLOADER is " +
                    "opening the door — it lets the phone accept new boot software. " +
                    "ROOT is the key you carry through it. They're two different " +
                    "steps, and the first one is the one that erases the phone."
            )
            TutText(
                "With root you can block ads system-wide, remove apps the maker forced " +
                    "on you, back up everything, automate things Android won't let you, " +
                    "and run modules that change how the phone behaves."
            )
            TutSpacer()
            TutLabel("Systemless — the safe way", TUT_GREEN)
            TutText(
                "Old-style root edited the actual Android system. Modern root " +
                    "(Magisk, and Sovereign) is \"systemless\": the real system is left " +
                    "untouched and the changes live in a separate layer that loads at " +
                    "boot. Nothing is permanently written over, which is why it's safer " +
                    "and easy to undo."
            )
        }

        // 2 ───────────────────────────────────────────────────────────────────
        TutorialSection(
            number = "2",
            title = "Before you start — read this part"
        ) {
            TutWarn("Unlocking the bootloader ERASES the whole phone.")
            TutText(
                "It's the first step, and there is no way around it. Back up photos, " +
                    "messages, two-factor codes and anything else first. Treat the phone " +
                    "as a fresh one afterward."
            )
            TutSpacer()
            TutLabel("The honest trade-offs", TUT_AMBER)
            TutBullet("Some banking, payment and streaming apps refuse to run on a rooted phone, or hide it — they check for root with a system called Play Integrity. Check the apps you can't live without before you commit.")
            TutBullet("Root is powerful: a bad app or command with root can do real damage. Only grant root to things you trust.")
            TutBullet("Rooting may void your warranty, and future system updates need a little extra care.")
            TutBullet("A phone that is carrier-locked or still being paid off may not allow unlocking at all — the OEM unlocking switch stays greyed out until the carrier releases it. If yours won't turn on, that's the wall you're hitting, and no guide can go around it.")
            TutBullet("Flashing the WRONG file, or a file for a different phone or build, is the #1 way people brick a device. Match it exactly.")
            TutSpacer()
            TutText(
                "None of this should scare you off — millions root safely. It just " +
                    "means going slow and not pasting commands you don't understand.",
                color = currentTheme().mutedText
            )
        }

        // 3 ───────────────────────────────────────────────────────────────────
        TutorialSection(
            number = "3",
            title = "What you need"
        ) {
            TutBullet("A supported phone (Sovereign targets the Google Pixel line) that you own and can afford to wipe.")
            TutBullet("A computer with a USB cable, and the platform tools (adb and fastboot) installed. These are Google's official tools.")
            TutBullet("A good cable, plugged straight into the computer — not through a hub. A flaky cable is behind more failed flashes than bad software is.")
            TutBullet("A charged phone — at least half full. A phone that dies mid-flash is a bad day.")
            TutBullet("Your exact build number — Settings > About phone > Build number. Everything you flash must match it.")
            TutBullet("The patched init_boot image for THAT exact build. Sovereign builds this for you; never grab a random one off the internet.")
            TutBullet("The STOCK init_boot image for your build, downloaded and kept safe BEFORE you start. It's your way back if anything goes wrong (section 5) — get it while everything is calm, not while you're panicking.")
            TutBullet("A full backup, and an hour of quiet time. Don't rush this on your way out the door.")
        }

        // 4 ───────────────────────────────────────────────────────────────────
        TutorialSection(
            number = "4",
            title = "The steps, start to finish"
        ) {
            TutText(
                "High level, the Sovereign flow is short. The exact commands are " +
                    "shown to you at each step when you run the flash — this is the map, " +
                    "not something to paste blindly.",
                color = currentTheme().mutedText
            )
            TutSpacer()
            TutStep("1", "Turn on Developer Options (tap Build number 7 times), then switch on USB debugging and OEM unlocking.")
            TutStep("2", "Reboot to the bootloader and unlock it. This is the step that wipes the phone. Confirm on the phone screen.")
            TutStep("3", "Set the phone back up, or at least get far enough to copy files to it.")
            TutStep("4", "Get the patched init_boot image for your exact build from Sovereign. Double-check the build matches — and if a file check (a hash) is shown, let it pass before you flash. That check exists to catch a corrupted download.")
            TutStep("5", "Reboot to the bootloader again and flash ONLY init_boot with that image. Nothing else.")
            TutStep("6", "Reboot. Open Sovereign — it should show you as rooted, and you're done.")
            TutStep("7", "From here on, you're the gatekeeper: every app that wants root has to ask you first. If you don't know why an app wants it, say no.")
            TutSpacer()
            TutWarn("Only ever flash init_boot. Never flash vbmeta with verification disabled — on a modern Pixel that can lock you out of your own encrypted data.")
        }

        // 5 ───────────────────────────────────────────────────────────────────
        TutorialSection(
            number = "5",
            title = "If something goes wrong"
        ) {
            TutLabel("You are not stuck.", TUT_GREEN)
            TutText(
                "Because systemless root changes nothing permanent, the way back is " +
                    "almost always simple: flash the stock init_boot image for your " +
                    "build, and the phone is exactly as it was before root."
            )
            TutText(
                "Phone won't boot at all? Hold the power and volume-down buttons " +
                    "together until the bootloader screen appears — that screen is " +
                    "where every rescue starts, and it works even when Android won't."
            )
            TutSpacer()
            TutLabel("Sovereign's safety net", currentTheme().accent)
            TutBullet("If a bad boot happens, Sovereign's guard steps in on its own: after a few failed boots it turns modules off but keeps the phone usable, and if it still struggles it drops root entirely so the phone always comes back.")
            TutBullet("A healthy boot resets the guard, so one bad module can't trap you.")
            TutBullet("When in doubt, don't flash more things to \"fix\" it. Go back to the stock init_boot first, then start over calmly.")
            TutSpacer()
            TutText(
                "Rule of thumb: if a guide ever tells you to disable verification or " +
                    "flash vbmeta to make something work, stop and ask first. That's the " +
                    "shortcut that bricks phones.",
                color = currentTheme().mutedText
            )
        }

        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(R.string.take_it_one_step_at_a_time_and_you_ll_be_fine_we),
            color = currentTheme().accent,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

// ── small building blocks ──────────────────────────────────────────────────

@Composable
private fun TutorialSection(
    number: String,
    title: String,
    startExpanded: Boolean = false,
    body: @Composable () -> Unit
) {
    var expanded by remember { mutableStateOf(startExpanded) }
    Spacer(Modifier.height(8.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip8()
            .background(currentTheme().accent.copy(alpha = 0.06f))
            .clickable { expanded = !expanded }
            .padding(vertical = 10.dp, horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .height(22.dp)
                .width(22.dp)
                .clip8()
                .background(currentTheme().accent.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center
        ) {
            Text(number, color = currentTheme().accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(10.dp))
        Text(
            title,
            color = currentTheme().bodyText,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f)
        )
        Text(
            if (expanded) "v" else ">",
            color = currentTheme().accent,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold
        )
    }
    if (expanded) {
        Column(modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 4.dp)) {
            body()
        }
    }
}

@Composable
private fun TutText(text: String, color: Color = currentTheme().bodyText) {
    Text(text, color = color, fontSize = 14.sp)
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun TutLabel(text: String, color: Color) {
    Text(text, color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun TutBullet(text: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        Text(stringResource(R.string.str_7), color = currentTheme().accent, fontSize = 14.sp)
        Spacer(Modifier.width(8.dp))
        Text(text, color = currentTheme().bodyText, fontSize = 14.sp)
    }
}

@Composable
private fun TutStep(number: String, text: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.Top) {
        Text("$number.", color = currentTheme().accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(8.dp))
        Text(text, color = currentTheme().bodyText, fontSize = 14.sp)
    }
}

@Composable
private fun TutWarn(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip8()
            .background(TUT_RED.copy(alpha = 0.10f))
            .padding(10.dp)
    ) {
        Text(stringResource(R.string.str_8), color = TUT_RED, fontSize = 13.sp)
        Spacer(Modifier.width(8.dp))
        Text(text, color = TUT_RED, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun TutSpacer() = Spacer(Modifier.height(10.dp))

private fun Modifier.clip8(): Modifier = this.clip(RoundedCornerShape(8.dp))
