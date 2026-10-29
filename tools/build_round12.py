#!/usr/bin/env python3
"""Round 12: Foxlink guided pairing - listening guidance, found-nothing
help, notification-denial honesty. Mechanical asserted edits on the
Round 11 MainActivity.kt base (b8edb997)."""
import hashlib, pathlib, sys

SRC = pathlib.Path.home() / "workspace/edit-round11/MainActivity.kt"
DST = pathlib.Path.home() / "workspace/edit-round12/MainActivity.kt"
DST.parent.mkdir(parents=True, exist_ok=True)

data = SRC.read_bytes()
assert hashlib.sha256(data).hexdigest().startswith("b8edb997"), "base hash drift"
text = data.decode("utf-8")

def swap(old, new, tag):
    global text
    n = text.count(old)
    assert n == 1, f"{tag}: anchor found {n} times (need 1)"
    text = text.replace(old, new, 1)
    print(f"ok {tag}")

# --- 1. state: notifDenied + searchingLong beside nearbyDenied ---
swap(
    "    var nearbyDenied by remember { mutableStateOf(false) }",
    "    var nearbyDenied by remember { mutableStateOf(false) }\n"
    "    var notifDenied by remember { mutableStateOf(false) }\n"
    "    var searchingLong by remember { mutableStateOf(false) }",
    "state declarations",
)

# --- 2. notif launcher records a denial (was: result ignored) ---
swap(
    "    ) { isGranted ->\n"
    "        if (Build.VERSION.SDK_INT >= 33 &&\n"
    "            context.checkSelfPermission(android.Manifest.permission.NEARBY_WIFI_DEVICES) != android.content.pm.PackageManager.PERMISSION_GRANTED",
    "    ) { isGranted ->\n"
    "        notifDenied = !isGranted\n"
    "        if (Build.VERSION.SDK_INT >= 33 &&\n"
    "            context.checkSelfPermission(android.Manifest.permission.NEARBY_WIFI_DEVICES) != android.content.pm.PackageManager.PERMISSION_GRANTED",
    "notif launcher denial record",
)

# --- 3. searching-long effect (30 s of Searching => guidance) ---
swap(
    "    LaunchedEffect(isPaired) {\n"
    "        if (isPaired) {\n"
    "            WirelessDebuggingManager.startConnectDiscovery(context, coroutineScope, onRefreshState)\n"
    "        }\n"
    "    }",
    "    LaunchedEffect(isPaired) {\n"
    "        if (isPaired) {\n"
    "            WirelessDebuggingManager.startConnectDiscovery(context, coroutineScope, onRefreshState)\n"
    "        }\n"
    "    }\n"
    "\n"
    "    // Round 12 (founder, Oct 29: a silent spinner makes people give\n"
    "    // up on the app): a search still empty after 30 seconds gets an\n"
    "    // honest explanation under the status line instead of spinning\n"
    "    // forever. Almost never a dead listener - it is a target whose\n"
    "    // wireless debugging is off, whose pairing screen is not open,\n"
    "    // or that sits on a different Wi-Fi network.\n"
    "    LaunchedEffect(wirelessStatus) {\n"
    "        searchingLong = false\n"
    "        if (wirelessStatus is WirelessStatus.Searching) {\n"
    "            kotlinx.coroutines.delay(30000)\n"
    "            searchingLong = true\n"
    "        }\n"
    "    }",
    "searching-long effect",
)

# --- 4. Arm Pairing else-branch: clear stale denial flags ---
swap(
    "                            } else {\n"
    "                                WirelessDebuggingManager.startPairingDiscovery(context, coroutineScope)\n"
    "                            }",
    "                            } else {\n"
    "                                nearbyDenied = false\n"
    "                                notifDenied = false\n"
    "                                WirelessDebuggingManager.startPairingDiscovery(context, coroutineScope)\n"
    "                            }",
    "arm else clear flags",
)

# --- 5. step-2 helper text: correct order, automatic promise kept honest ---
swap(
    '                    text = "Arm pairing and tap \'Pair device with pairing code\' in system settings. Submit the code via notification.",',
    '                    text = "Arm pairing first, then open \'Pair device with pairing code\' on the phone you are pairing and leave that screen open. Foxlink finds it by itself and asks for the code in a notification.",',
    "step-2 helper text",
)

# --- 6+7. not-paired branch: listening explainer + 30 s help + notif-denied note ---
nearby_block = (
    "                if (nearbyDenied) {\n"
    "                    Spacer(modifier = Modifier.height(4.dp))\n"
    "                    Text(\n"
    '                        text = "Nearby devices permission is off \\u2014 Android hides pairing services from Foxlink without it, so searching would find nothing. Tap Arm Pairing to ask again, or allow it in App info \\u2192 Permissions.",\n'
    "                        color = Color(0xFFF87171),\n"
    "                        fontSize = 11.sp\n"
    "                    )\n"
    "                }"
)
guidance = (
    "                if (wirelessStatus is WirelessStatus.Searching) {\n"
    "                    Spacer(modifier = Modifier.height(4.dp))\n"
    "                    Text(\n"
    '                        text = "Listening on this Wi-Fi. Foxlink only hears a phone whose Wireless debugging is ON with its pairing screen open. Pairing this phone? Foxlink keeps listening in the background \\u2014 use Step 1 to turn Wireless debugging ON and tap \'Pair device with pairing code\', and the code goes in the notification Foxlink sends you.",\n'
    "                        color = Color.Gray,\n"
    "                        fontSize = 11.sp\n"
    "                    )\n"
    "                }\n"
    "                if (searchingLong) {\n"
    "                    Spacer(modifier = Modifier.height(4.dp))\n"
    "                    Text(\n"
    '                        text = "Still nothing after 30 seconds. Usual causes: Wireless debugging is OFF on the phone you are pairing, its pairing screen is not open, or it is on a different Wi-Fi network. Fix any of those and Foxlink will find it on its own \\u2014 or use Manual Fallback below.",\n'
    "                        color = Color(0xFFFBBF24),\n"
    "                        fontSize = 11.sp\n"
    "                    )\n"
    "                }\n"
)
notif_block = (
    "\n"
    "                if (notifDenied) {\n"
    "                    Spacer(modifier = Modifier.height(4.dp))\n"
    "                    Text(\n"
    '                        text = "Notifications are off \\u2014 the pairing code prompt is a notification with a code box, like Shizuku\'s, and Android will not show it while notifications are denied. Allow notifications for Sovereign in App info \\u2192 Permissions, or use Manual Fallback below.",\n'
    "                        color = Color(0xFFF87171),\n"
    "                        fontSize = 11.sp\n"
    "                    )\n"
    "                }"
)
swap(nearby_block, guidance + nearby_block + notif_block, "pairing guidance blocks")

# --- 8. paired branch: searching explainer under the connect status ---
swap(
    "                    fontSize = 12.sp\n"
    "                )\n"
    "\n"
    "                TextButton(onClick = { showManualFallback = !showManualFallback }) {\n"
    "                    Text(\n"
    '                        text = if (showManualFallback) "Hide Manual" else "Manual Connect Fallback",',
    "                    fontSize = 12.sp\n"
    "                )\n"
    "                if (wirelessStatus is WirelessStatus.Searching) {\n"
    "                    Spacer(modifier = Modifier.height(2.dp))\n"
    "                    Text(\n"
    '                        text = "Looking for the paired phone\'s connect service. It appears when that phone\'s Wireless debugging is ON and it is on this Wi-Fi \\u2014 for this phone, that is the Step 1 switch.",\n'
    "                        color = Color.Gray,\n"
    "                        fontSize = 11.sp\n"
    "                    )\n"
    "                }\n"
    "\n"
    "                TextButton(onClick = { showManualFallback = !showManualFallback }) {\n"
    "                    Text(\n"
    '                        text = if (showManualFallback) "Hide Manual" else "Manual Connect Fallback",',
    "paired searching explainer",
)

out = text.encode("utf-8")
DST.write_bytes(out)
h = hashlib.sha256(out).hexdigest()
print(f"wrote {DST} {len(out)} bytes sha256 {h}")
# sanity: brace balance unchanged in delta terms (opens == closes delta vs base)
b_open, b_close = data.decode('utf-8').count('{'), data.decode('utf-8').count('}')
n_open, n_close = text.count('{'), text.count('}')
print(f"braces base {b_open}/{b_close} new {n_open}/{n_close} delta {(n_open-b_open)}/{(n_close-b_close)}")
assert (n_open - b_open) == (n_close - b_close), "brace delta unbalanced"
print("BUILD OK")
