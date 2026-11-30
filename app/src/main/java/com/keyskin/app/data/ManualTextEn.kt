package com.keyskin.app.data

/** English text of the manual. Same order and markers as ManualActivity.SECTIONS. */
object ManualTextEn {

    const val BOTH = 0
    const val PRO_ONLY = 1

    val SECTIONS: List<Triple<String, String, Int>> = listOf(
        Triple(
            "1. What KeySkin does",
            "It draws a set of keys as translucent icons floating over your game or app; tapping an icon presses a key (for example WASD, Q, E or number keys).\n" +
                "Good for: emulator games and cloud or remote-streaming games that expect a keyboard, and any case where you just want a few common keys at fixed positions.\n" +
                "Position, size, opacity, icon, pressed effect and vibration are all adjustable; you can drag to reorder, hide or lock keys.\n" +
                "Version: 4.4.240 (versionCode 761)",
            BOTH,
        ),
        Triple(
            "2. Permissions (what each one is for)",
            "1) Overlay permission (display over other apps)\n" +
                "   Lets the keys float above other apps. Without it the service cannot start and the home screen shows \"not granted\".\n\n" +
                "2) Accessibility permission (AccessibilityService)\n" +
                "   Used only to tell whether the soft keyboard is currently showing, by checking for an IME-type window.\n" +
                "   · It does not read what you type, does not record passwords, does not capture screen content and makes no network requests.\n" +
                "   · It is only needed when \"pause while typing\" is on; with that feature off you can deny it forever.\n" +
                "   · Once that feature is off, the accessibility service is effectively unused and can be revoked in system settings.\n" +
                "   · When root or Shizuku is available, tapping \"Accessibility permission\" writes the setting directly through the privileged channel instead of opening the settings page; it only falls back to system settings when no channel is available.\n\n" +
                "3) root or Shizuku (either one, or both)\n" +
                "   For a key to be really pressed, the input event must be injected with system privileges; an ordinary app cannot do it.\n" +
                "   · root mode: starts an injector process through su. Most reliable.\n" +
                "   · Shizuku mode: no root needed; Shizuku starts the same injector as shell (install and start Shizuku, then grant KeySkin).\n" +
                "   With both enabled root wins; if root is unavailable it falls back to Shizuku.",
            BOTH,
        ),
        Triple(
            "3. First use (three steps)",
            "Step 1: Grant the overlay permission (Settings page → Permissions → Overlay).\n" +
                "Step 2: Pick a privileged channel — tap \"root mode\" if the phone is rooted; otherwise install and start Shizuku, tap \"Shizuku mode\" and follow the prompts.\n" +
                "   KeySkin checks for root on launch: without root the button shows \"root unavailable\"; tapping it re-checks and requests su, and if that still fails it keeps showing \"root unavailable\", in which case use Shizuku mode.\n" +
                "Step 3: Tap \"Start service\" on the home screen; the overlay appears and tapping icons sends keys.",
            BOTH,
        ),
        Triple(
            "4. Creating a key",
            "Home → \"New key\" opens the key editor:\n" +
                "· Name: can be left empty; when empty the list and pickers show the key-code summary (such as 1, esc, F5) instead of a pile of \"Unnamed\".\n" +
                "· Normal image / pressed image: transparent PNGs, from gallery, files or the built-in asset library. The library holds 50 pixel-art key images, three per row, apply on tap and close automatically.\n" +
                "· Size (20–400dp), opacity (10%–100%), blink delay and similar values: drag the slider, or tap the number above it to type a value.\n" +
                "· Vibration: follow the home screen / vibrate while held / off; repeat vibration while held (count and interval) can be set separately.\n" +
                "· Lock position: when on, the key cannot be dragged in normal use or in edit mode.\n" +
                "· Stay pressed after a tap: when on, one tap keeps showing the \"pressed\" artwork until you tap again — handy for toggle-like indicators.\n" +
                "· Follow global opacity: on by default, so the key uses the home screen's overall opacity slider; turn it off and only its own opacity slider applies.\n" +
                "· Mapping actions: one key can carry several actions (for example Ctrl down + Q down + Q up).",
            BOTH,
        ),
        Triple(
            "5. Mapping actions: single shot and hold",
            "One mapping action = one key code + one hold mode.\n" +
                "· No hold (tap to release): sends the key once on press — the usual single shot.\n" +
                "· Hold until release: a real long press, for running, jumping, building and anything you keep held.\n" +
                "· Hold until tapped again (toggle): first tap presses, second tap releases.\n" +
                "· Delay: wait this many milliseconds before sending the key, for key combinations.\n" +
                "These three cover almost everything: single shot, real long press, and toggle.",
            BOTH,
        ),
        Triple(
            "6. Function actions",
            "Location: bottom of the mapping actions page → \"Add function action\" → pick a type. Inside:\n" +
                "· \"Select keys\" shows checkbox cards; multi-select keys from the home screen and confirm.\n" +
                "· The selected keys are listed line by line below, each removable individually.\n" +
                "· Cancel / Confirm at the bottom; confirming adds the action to the mapping list, and tapping an existing one lets you change its keys.\n\n" +
                "Four types:\n" +
                "· Disable keys: pressing turns off the selected keys (clears their \"Enable\").\n" +
                "· Enable keys: pressing turns the selected keys back on.\n" +
                "· Hide: pressing makes the selected keys invisible (still tappable and still working).\n" +
                "· Unhide: pressing makes them visible again.\n\n" +
                "Optional \"restore on second press / stop enabling / restore visibility / hide again\": when on, the action is a toggle and the second press returns the keys to their previous state; when off, each press just flips them once.\n" +
                "Timing: it applies the moment you press, with no delay; if you were actually trying to drag that key, the change is rolled back from the snapshot when the drag starts, so no side effects remain.\n" +
                "The key that runs the action is never affected itself (otherwise the second press could not reach it).",
            BOTH,
        ),
        Triple(
            "7. Home key list",
            "· Enable: when off the key is not drawn and takes no touches — temporarily disabled while its configuration is kept.\n" +
                "· Hide: when on the key is fully transparent, invisible but still tappable and still effective; unhiding restores its own opacity (key setting plus global opacity).\n" +
                "· Lock: when on the key cannot be dragged or resized in edit mode.\n" +
                "· Reorder: long-press a row for about 0.45s to pick it up, drag up or down, release to save.\n" +
                "· Preview: tap the small icon on the left to briefly show the key's \"pressed\" look without opening the editor.\n" +
                "· The header (Enable / Hide / Lock) stays fixed while the list scrolls.",
            BOTH,
        ),
        Triple(
            "8. Pausing and exiting",
            "1) Pause in portrait: the overlay hides in portrait and returns in landscape (off by default on a fresh install).\n" +
                "2) Pause while typing: the overlay hides when the soft keyboard appears and returns when it closes; needs the accessibility permission (on by default on a fresh install).\n" +
                "3) The single button on the home screen covers three states: not started = \"Start service\", running = \"Running · tap to pause\", paused = \"Paused · tap to resume\"; one tap switches state and every switch shows a toast. There are no separate pause/resume buttons.\n" +
                "4) Close & exit, on the home screen or in the notification: stops the overlay, shuts down the injector, removes the notification and exits the app.\n" +
                "The rule is \"whoever paused it resumes it\": while something is paused by portrait or typing, another manual action will not force it back on.",
            BOTH,
        ),
        Triple(
            "9. Backups and built-in preset",
            "Settings page → Backup:\n" +
                "· Export: creates a zip with the parameters plus every key's images; the filename carries a timestamp, ready for another device or an archive.\n" +
                "· Import: first choose the source —\n" +
                "   - Choose file: pick a previously exported zip from the phone;\n" +
                "   - Built-in preset: a card list, one preset per row (currently \"Built-in 1\" with 12 keys), tap to import.\n" +
                "   Then choose where it lands (neither option deletes your existing keys):\n" +
                "   - Import into current group: the keys of the group selected when exporting are merged into the current group, which is renamed to that group's name (a default group's name is kept); the package's other groups are created as new groups.\n" +
                "   - New group: the package's groups are created as brand-new groups and the current group is left untouched; a default group becomes \"Default(2)\".\n" +
                "   - Name clashes get a number: GroupA → GroupA(2) → GroupA(3). Old packages without groups (like the built-in preset) merge straight into the current group, or create one \"Imported group\".\n" +
                "   - An automatic backup is taken first; after a successful import a bar appears at the bottom — tap Undo within 5 seconds to roll the whole import back (new keys, images and groups are removed, group names and the selected group return to the previous state).\n" +
                "The package contains: position, size, opacity, enabled, hidden, locked, pixel style, vibration settings, and all mapping and function actions;\n" +
                "on import, keys referenced by function actions are rewritten to the new keys, so they keep working afterwards.",
            BOTH,
        ),
        Triple(
            "10. Appearance, defaults and more",
            "Settings page → Appearance:\n" +
                "· Turn on \"Follow system dark mode\": fully follows the phone's dark setting.\n" +
                "· Turn off: \"Dark mode\" decides on its own; the switch applies immediately and is remembered.\n\n" +
                "Fresh-install defaults: follow system, pause while typing, pixel style and vibration on press are on; pause in portrait is off; global scale 100%, global opacity 50%, vibration duration 20ms.\n\n" +
                "At the bottom of the settings page: this manual and About (which also holds the changelog).",
            BOTH,
        ),
        Triple(
            "11. FAQ",
            "Q: I tapped Start service but no overlay appears.\n" +
                "A: Check whether Overlay is granted at the top of the home screen, then whether it was hidden by portrait pause or typing pause (the status line says \"Paused\").\n\n" +
                "Q: Icons respond but the game does not.\n" +
                "A: The injection channel is probably not ready. Open Settings → \"App log (diagnostics)\" and read the last lines; \"channel is null\" or ERR means root or Shizuku is not connected. Make sure one of them is on and Shizuku shows \"connected\".\n\n" +
                "Q: The root button keeps showing \"root unavailable\".\n" +
                "A: No su was detected or the request was denied. Tapping the button re-checks and requests it; without root everything still works using Shizuku mode.\n\n" +
                "Q: Shizuku is running but KeySkin says it is not installed.\n" +
                "A: The new package name of Shizuku 13 (moe.shizuku.privileged.api) is supported; if it still fails, confirm KeySkin is in Shizuku's authorized list, then tap \"Shizuku mode\" again.\n\n" +
                "Q: Pause while typing does not work.\n" +
                "A: Make sure \"pause while typing\" is checked and the accessibility status says \"on\". Some systems require you to enable KeySkin's accessibility service manually in system settings.\n\n" +
                "Q: How do I shut it down completely?\n" +
                "A: Use \"Close & exit\" on the home screen or in the notification — it stops the overlay service, shuts down the injector and exits the app.",
            BOTH,
        ),
        Triple(
            "12. Notes",
            "KeySkin is a local tool: it never uploads key configurations, images or usage records; everything stays on the device (SharedPreferences plus app-private storage).\n" +
                "Author: YouWos  |  Development supported by Doubao AI.",
            BOTH,
        ),
        // ------------- Pro-only sections below -------------
        Triple(
            "Pro · 0. Standard vs Pro",
            "Keys, mapping actions, function actions, backups and appearance are identical in both versions; only these differ:\n\n" +
                "· Mapping action repeat mode (fixed count / repeat while held), repeat count and repeat interval: Pro only.\n" +
                "  In the standard version the same key sends its code once; the configuration is preserved.\n" +
                "· \"Repeat while held (backup)\" in the hold mode list: Pro only.\n" +
                "· \"Blink while held\" and the blink delay slider in the key editor: Pro only.\n" +
                "· \"State binding\" in the key editor: Pro only.\n\n" +
                "Available in the standard version at all times: single shot, real long press, toggle hold, delay, per-key vibration (including repeat vibration),\n" +
                "function actions (disable / enable / hide / unhide), hide and lock, export/import and the built-in preset, dark mode.\n" +
                "After reverting to the standard version those four Pro features are simply hidden and inactive; all configuration is kept.",
            PRO_ONLY,
        ),
        Triple(
            "Pro · 1. Unlocking and reverting",
            "· Entry: the \"Debug tools\" button at the bottom of About → a single input dialog → enter the passphrase → Confirm. On success a dialog explains the newly unlocked features with a \"OK\" button.\n" +
                "· Passphrase: 9264944243649633744543 — it is public, the same string is also in the repo README, no request needed.\n" +
                "· The button always reads \"Debug tools\" whether Pro is on or off; one passphrase toggles both ways: enter it to unlock, enter it again to switch back.\n" +
                "· Typing the four Chinese characters 更新弹窗 also opens this version's What's New dialog.\n" +
                "· The passphrase is stored only on this device; changing phones, reinstalling or clearing data requires entering it again.\n" +
                "· To revert: use the same \"Debug tools\" button at the bottom of About and enter the same passphrase again → Pro switches off immediately, every Pro feature is withdrawn, no configuration is deleted.\n" +
                "· After unlocking, this manual automatically appends the sections below (differences, repeat, blink while held, state binding); after reverting they are hidden again.\n" +
                "· Function actions (disable / enable / hide / unhide) work in the standard version and are not part of Pro.",
            PRO_ONLY,
        ),
        Triple(
            "Pro · 2. Repeat",
            "After unlocking, the mapping action page adds:\n" +
                "· Repeat mode: fixed count / repeat while held;\n" +
                "· Repeat count and repeat interval (ms);\n" +
                "· \"Repeat while held (backup)\" in the hold mode list.\n" +
                "These controls are hidden in the standard version; the same configuration sends the code once there, and unlocking restores the original repeat settings without re-tuning anything.",
            PRO_ONLY,
        ),
        Triple(
            "Pro · 3. Blink while held",
            "In the key editor, below \"Images\", you can turn on \"Blink while held\" and set the blink delay (20–500ms; tap the number to type it).\n" +
                "When on, holding the key alternates the artwork between the normal and pressed images at that interval instead of staying on the pressed image.\n" +
                "If the key also has a state binding, the bound key blinks in the same rhythm, never out of step.",
            PRO_ONLY,
        ),
        Triple(
            "Pro · 4. State binding",
            "In the key editor, below \"Key name\": turn on \"State binding\" → tap \"Select key\" → pick another key.\n" +
                "The effect is mutual: pressing A shows B as pressed too, pressing B shows A as pressed too, and both restore on release.\n" +
                "Only the visuals are synced — no key code is sent on the other's behalf, so B does not send an extra key because A was pressed.\n" +
                "To cancel, choose \"Unbind\" in the same dialog.",
            PRO_ONLY,
        ),
        Triple(
            "Pro · 5. Pro FAQ",
            "Q: Why does a key send its code only once before unlocking?\n" +
                "A: That key has repeat configured. This is expected in the standard version: the configuration is kept and runs as a single shot; unlock Pro to restore the repeat.\n\n" +
                "Q: Do function actions need re-saving after an update?\n" +
                "A: Fixed. Early versions stored the \"disable keys\" type as 0, which failed to read back; it is now corrected automatically, so existing function actions work right after the update.\n\n" +
                "Q: Do bindings or function actions break after importing a configuration?\n" +
                "A: Fixed. On import, binding targets and function action targets are rewritten to the new keys' uids.",
            PRO_ONLY,
        ),
    )
}


