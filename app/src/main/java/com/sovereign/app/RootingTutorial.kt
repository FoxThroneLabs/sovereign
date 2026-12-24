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
            tr(R.string.rtm_a_plain_english_walkthrough_what_rooting),
            color = currentTheme().mutedText,
            fontSize = 13.sp
        )
        Spacer(Modifier.height(6.dp))
        Text(
            tr(R.string.rtm_five_short_sections_if_you_only),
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
                text = if (open) tr(R.string.rt_hide_the_guide) else tr(R.string.rt_read_the_guide),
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
            title = tr(R.string.rt_what_rooting_is_in_plain_words),
            startExpanded = true
        ) {
            TutText(
                tr(R.string.rtm_your_phone_ships_locked_down_there)
            )
            TutText(
                tr(R.string.rtm_two_words_worth_keeping_separate_unlocking)
            )
            TutText(
                tr(R.string.rtm_with_root_you_can_block_ads)
            )
            TutSpacer()
            TutLabel(tr(R.string.rt_systemless_the_safe_way), TUT_GREEN)
            TutText(
                tr(R.string.rtm_old_style_root_edited_the_actual)
            )
        }

        // 2 ───────────────────────────────────────────────────────────────────
        TutorialSection(
            number = "2",
            title = tr(R.string.rt_before_you_start_read_this_part)
        ) {
            TutWarn(tr(R.string.rt_unlocking_the_bootloader_erases_the_whole))
            TutText(
                tr(R.string.rtm_it_s_the_first_step_and)
            )
            TutSpacer()
            TutLabel(tr(R.string.rt_the_honest_trade_offs), TUT_AMBER)
            TutBullet(tr(R.string.rt_some_banking_payment_and_streaming_apps))
            TutBullet(tr(R.string.rt_root_is_powerful_a_bad_app))
            TutBullet(tr(R.string.rt_rooting_may_void_your_warranty_and))
            TutBullet(tr(R.string.rt_a_phone_that_is_carrier_locked))
            TutBullet(tr(R.string.rt_flashing_the_wrong_file_or_a))
            TutSpacer()
            TutText(
                tr(R.string.rtm_none_of_this_should_scare_you),
                color = currentTheme().mutedText
            )
        }

        // 3 ───────────────────────────────────────────────────────────────────
        TutorialSection(
            number = "3",
            title = tr(R.string.rt_what_you_need)
        ) {
            TutBullet(tr(R.string.rt_a_supported_phone_sovereign_targets_the))
            TutBullet(tr(R.string.rt_a_computer_with_a_usb_cable))
            TutBullet(tr(R.string.rt_a_good_cable_plugged_straight_into))
            TutBullet(tr(R.string.rt_a_charged_phone_at_least_half))
            TutBullet(tr(R.string.rt_your_exact_build_number_settings_about))
            TutBullet(tr(R.string.rt_the_patched_init_boot_image_for))
            TutBullet(tr(R.string.rt_the_stock_init_boot_image_for))
            TutBullet(tr(R.string.rt_a_full_backup_and_an_hour))
        }

        // 4 ───────────────────────────────────────────────────────────────────
        TutorialSection(
            number = "4",
            title = tr(R.string.rt_the_steps_start_to_finish)
        ) {
            TutText(
                tr(R.string.rtm_high_level_the_sovereign_flow_is),
                color = currentTheme().mutedText
            )
            TutSpacer()
            TutStep("1", tr(R.string.rt_turn_on_developer_options_tap_build))
            TutStep("2", "Reboot to the bootloader and unlock it. This is the step that wipes the phone. Confirm on the phone screen.")
            TutStep("3", tr(R.string.rt_set_the_phone_back_up_or))
            TutStep("4", tr(R.string.rt_get_the_patched_init_boot_image))
            TutStep("5", "Reboot to the bootloader again and flash ONLY init_boot with that image. Nothing else.")
            TutStep("6", tr(R.string.rt_reboot_open_sovereign_it_should_show))
            TutStep("7", tr(R.string.rt_from_here_on_you_re_the))
            TutSpacer()
            TutWarn(tr(R.string.rt_only_ever_flash_init_boot_never))
        }

        // 5 ───────────────────────────────────────────────────────────────────
        TutorialSection(
            number = "5",
            title = tr(R.string.rt_if_something_goes_wrong)
        ) {
            TutLabel(tr(R.string.rt_you_are_not_stuck), TUT_GREEN)
            TutText(
                tr(R.string.rtm_because_systemless_root_changes_nothing_permanent)
            )
            TutText(
                tr(R.string.rtm_phone_won_t_boot_at_all)
            )
            TutSpacer()
            TutLabel(tr(R.string.rt_sovereign_s_safety_net), currentTheme().accent)
            TutBullet(tr(R.string.rt_if_a_bad_boot_happens_sovereign))
            TutBullet(tr(R.string.rt_a_healthy_boot_resets_the_guard))
            TutBullet(tr(R.string.rt_when_in_doubt_don_t_flash))
            TutSpacer()
            TutText(
                tr(R.string.rtm_rule_of_thumb_if_a_guide),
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
