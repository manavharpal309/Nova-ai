package com.nova.live

object PermissionCatalog {

    data class Item(
        val kind: String,
        val title: String,
        val desc: String,
        val icon: String,
        val tone: String
    )

    data class Group(
        val title: String,
        val items: List<Item>
    )

    val groups: List<Group> = listOf(
        Group(
            "Zaroori",
            listOf(
                Item("mic", "Microphone", "Voice, wake word 'Nova' aur voice commands", "mic", "blue"),
                Item("notif_perm", "Notifications", "Reminders, briefing aur alerts dikhane ke liye", "bell", "amber"),
                Item("battery", "Battery optimization", "Background me wake word aur agents chalein", "bolt", "green"),
                Item("exact_alarm", "Exact alarms", "Reminders bilkul sahi time par bajen", "bell", "pink"),
                Item("install", "Install unknown apps", "Nova ke update APK install karne ke liye", "download", "sky")
            )
        ),
        Group(
            "Messages & Calls",
            listOf(
                Item("sms_read", "SMS read", "OTP, bank alerts aur messages padhna", "send", "green"),
                Item("phone", "Phone, SMS & Call answer", "Call lagana/uthana aur SMS bhejna", "phone", "green"),
                Item("call_log", "Call log", "Recent aur missed calls dekhna", "history", "amber"),
                Item("contacts", "Contacts read", "Naam, number aur email dhoondhna", "user", "green"),
                Item("write_contacts", "Save contact", "Naya contact save karna", "plus", "blue")
            )
        ),
        Group(
            "Camera, Media & Location",
            listOf(
                Item("camera", "Camera", "Photo, vision aur QR scan", "camera", "green"),
                Item("media", "Photos & Media", "Gallery ke photos aur videos dhoondhna", "search", "pink"),
                Item("location", "Location", "Current GPS address aur coordinates", "globe", "sky"),
                Item("files", "All files access", "Files, PDF aur documents padhna/likhna", "download", "sky")
            )
        ),
        Group(
            "Calendar & Health",
            listOf(
                Item("calendar", "Calendar", "Events padhna aur add karna", "calendar", "green"),
                Item("health", "Health Connect", "Steps, sleep, heart rate aur workouts", "heart", "pink")
            )
        ),
        Group(
            "Special access",
            listOf(
                Item("notifications", "Notification access", "Notifications padhna aur auto-reply", "bell", "blue"),
                Item("accessibility", "Accessibility service", "Screen padhna, tap/swipe aur macros", "accessibility", "violet"),
                Item("usage", "Usage access", "Screen time aur app usage", "history", "accent"),
                Item("overlay", "Display over other apps", "Floating Nova bubble", "phone", "amber"),
                Item("write_settings", "Modify system settings", "Brightness aur system settings badalna", "settings", "sky"),
                Item("dnd", "Do Not Disturb access", "Silent, vibrate ya normal mode", "moon", "violet"),
                Item("termux", "Termux permission", "APK build, shell commands aur OpenCode agent", "bolt", "amber")
            )
        )
    )

    val all: List<Item> = groups.flatMap { it.items }

    fun byKind(kind: String): Item? = all.firstOrNull { it.kind == kind }
}
