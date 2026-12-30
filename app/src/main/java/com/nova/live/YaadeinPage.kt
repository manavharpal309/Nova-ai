package com.nova.live

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class YaadeinPage(
    private val activity: MainActivity,
    private val onChatPrompt: (String) -> Unit
) {
    private var content: LinearLayout? = null
    private var rootView: View? = null

    fun view(): View {
        val scroll = ScrollView(activity).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            isFillViewport = true
            clipToPadding = false
            isVerticalScrollBarEnabled = false
        }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(NovaUi.dp(activity, 18), NovaUi.dp(activity, 8), NovaUi.dp(activity, 18), NovaUi.dp(activity, 20))
        }
        scroll.addView(box)
        content = box
        rootView = scroll
        refresh()
        return scroll
    }

    fun refresh() {
        val box = content ?: return
        box.removeAllViews()

        box.addView(TextView(activity).apply {
            text = "Yaadein"
            setTextColor(NovaUi.text)
            textSize = 23f
            typeface = NovaUi.inter(activity, 700)
            includeFontPadding = false
        })
        box.addView(View(activity).apply {
            background = if (Glass.active()) NovaUi.primaryGradient(activity, 2f)
            else NovaUi.rounded(activity, NovaUi.accent, 2f)
            layoutParams = LinearLayout.LayoutParams(
                NovaUi.dp(activity, 58),
                NovaUi.dp(activity, 3)
            ).apply { topMargin = NovaUi.dp(activity, 5) }
        })
        box.addView(TextView(activity).apply {
            text = "Jo Nova tumhare baare me yaad rakhti hai — sab kuch tumhare phone me."
            setTextColor(NovaUi.subtext)
            textSize = 13f
            typeface = NovaUi.inter(activity, 400)
            setPadding(0, NovaUi.dp(activity, 4), 0, NovaUi.dp(activity, 6))
        })

        val memories = try {
            MemoryStore.all(activity)
        } catch (_: Throwable) {
            emptyList()
        }
        val learned = try {
            AgentStore.memories(activity)
        } catch (_: Throwable) {
            emptyList()
        }

        // Mere baare me
        val about = card("Mere baare me", "user", NovaUi.blue)
        about.addView(cardSub("Personal info, pasand, routines, episodes, summaries aur promises jo Nova ne yaad rakhe."))
        if (memories.isEmpty()) {
            about.addView(emptyText("Abhi kuch yaad nahi hai.\nChat me bolo — \"Yaad rakho: mera favourite colour blue hai\"."))
        } else {
            for (item in memories.reversed()) {
                about.addView(memoryRow(item))
            }
        }
        val addBtn = NovaUi.softButton(activity, "+  Chat me naya yaad karwao", NovaUi.accent, {
            onChatPrompt("Yaad rakho: ")
        }, 42).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                NovaUi.dp(activity, 42)
            ).apply { topMargin = NovaUi.dp(activity, 8) }
        }
        about.addView(addBtn)
        box.addView(about)

        // Sikhe hue tasks
        val tasks = card("Sikhe hue tasks", "check", NovaUi.green)
        tasks.addView(cardSub("Agent ne jo kaam seekhe aur poore kiye."))
        if (learned.isEmpty()) {
            tasks.addView(emptyText("Abhi koi seekha hua task nahi.\nJab Nova koi kaam karegi, uska record yahan aayega."))
        } else {
            for (item in learned.reversed()) {
                tasks.addView(learnedRow(item))
            }
        }
        box.addView(tasks)

        // Backup & restore
        val backup = card("Backup & restore", "download", NovaUi.violet)
        backup.addView(cardSub("Saari yaadein, notes aur seekhe tasks clipboard me copy/restore karo."))
        val backupRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = NovaUi.dp(activity, 10) }
        }
        backupRow.addView(backupButton("Backup karo", "upload", NovaUi.accent) { exportBackup(memories) }, weight(0, 5))
        backupRow.addView(backupButton("Restore karo", "download", NovaUi.violet) { importBackup() }, weight(5, 0))
        backup.addView(backupRow)
        box.addView(backup)

        // Memory settings
        val settings = card("Memory settings", "settings", NovaUi.amber)
        val enabled = Prefs.memoryEnabled(activity)
        settings.addView(toggleRow(
            "Yaadein yaad rakho",
            "Off karne par Nova naye personal details save nahi karegi.",
            enabled
        ) { checked ->
            Prefs.get(activity).edit().putBoolean(Prefs.KEY_MEMORY_ENABLED, checked).apply()
            toast(if (checked) "Yaadein on ho gayi" else "Yaadein off ho gayi")
        })
        val clearBtn = NovaUi.softButton(activity, "Saari yaadein clear karo", NovaUi.danger, {
            AlertDialog.Builder(activity)
                .setTitle("Saari yaadein clear karo?")
                .setMessage("Nova tumhare baare me jo kuch yaad rakhti hai woh hat jayega. Learned tasks aur notes alag rahenge.")
                .setPositiveButton("Haan, clear") { _, _ ->
                    try {
                        MemoryStore.run(activity, "clear", "", "", "")
                        toast("Saari yaadein clear ho gayi")
                        refresh()
                    } catch (_: Throwable) {
                        toast("Clear nahi hua")
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }, 42).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                NovaUi.dp(activity, 42)
            ).apply { topMargin = NovaUi.dp(activity, 8) }
        }
        settings.addView(clearBtn)
        box.addView(settings)
    }

    private fun card(title: String, icon: String, tint: Int): LinearLayout {
        val card = NovaUi.clayCard(activity, 24f).apply {
            setPadding(NovaUi.dp(activity, 16), NovaUi.dp(activity, 14), NovaUi.dp(activity, 16), NovaUi.dp(activity, 14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = NovaUi.dp(activity, 10) }
        }
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val iconBg = FrameLayout(activity).apply {
            background = NovaUi.rounded(activity, Clay.withAlpha(tint, 24), 15f)
        }
        iconBg.addView(NovaIconView(activity).apply {
            name = icon
            this.tint = tint
        }, FrameLayout.LayoutParams(NovaUi.dp(activity, 18), NovaUi.dp(activity, 18), Gravity.CENTER))
        header.addView(iconBg, LinearLayout.LayoutParams(NovaUi.dp(activity, 34), NovaUi.dp(activity, 34)))
        header.addView(TextView(activity).apply {
            text = title
            setTextColor(NovaUi.text)
            textSize = 17f
            typeface = NovaUi.inter(activity, 700)
            setPadding(NovaUi.dp(activity, 10), 0, 0, 0)
        })
        card.addView(header)
        return card
    }

    private fun cardSub(text: String): TextView = TextView(activity).apply {
        this.text = text
        setTextColor(NovaUi.subtext)
        textSize = 12.5f
        typeface = NovaUi.inter(activity, 400)
        setLineSpacing(NovaUi.dp(activity, 2).toFloat(), 1f)
        setPadding(0, NovaUi.dp(activity, 6), 0, 0)
    }

    private fun emptyText(text: String): TextView = TextView(activity).apply {
        this.text = text
        setTextColor(NovaUi.subtext)
        textSize = 13f
        typeface = NovaUi.inter(activity, 400)
        gravity = Gravity.CENTER
        setLineSpacing(NovaUi.dp(activity, 3).toFloat(), 1f)
        setPadding(NovaUi.dp(activity, 8), NovaUi.dp(activity, 18), NovaUi.dp(activity, 8), NovaUi.dp(activity, 18))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    private fun memoryRow(item: JSONObject): View {
        val text = item.optString("text", "").trim()
        val kind = item.optString("kind", "fact")
        val at = item.optLong("at", 0L)
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, NovaUi.dp(activity, 9), 0, NovaUi.dp(activity, 9))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val textBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val top = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val kindColor = when (kind) {
            "person" -> NovaUi.blue
            "preference" -> NovaUi.pink
            "routine" -> NovaUi.violet
            "event" -> NovaUi.amber
            "feeling" -> NovaUi.pink
            "promise" -> NovaUi.green
            "episode" -> NovaUi.sky
            "summary" -> NovaUi.violet
            else -> NovaUi.sky
        }
        top.addView(TextView(activity).apply {
            this.text = kind
            setTextColor(kindColor)
            textSize = 10f
            typeface = NovaUi.inter(activity, 700)
            setPadding(NovaUi.dp(activity, 8), NovaUi.dp(activity, 2), NovaUi.dp(activity, 8), NovaUi.dp(activity, 2))
            background = NovaUi.rounded(activity, Clay.withAlpha(kindColor, 24), 10f)
        })
        if (at > 0) {
            top.addView(TextView(activity).apply {
                this.text = "  " + SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(at))
                setTextColor(NovaUi.subtext)
                textSize = 10.5f
                typeface = NovaUi.inter(activity, 400)
            })
        }
        textBox.addView(top)
        textBox.addView(TextView(activity).apply {
            this.text = text
            setTextColor(NovaUi.text)
            textSize = 14f
            typeface = NovaUi.inter(activity, 400)
            setLineSpacing(NovaUi.dp(activity, 2).toFloat(), 1f)
            setPadding(0, NovaUi.dp(activity, 4), 0, 0)
        })
        row.addView(textBox)
        val del = NovaUi.iconButton(activity, "close", 30, NovaUi.subtext, NovaUi.card) {
            try {
                MemoryStore.run(activity, "forget", text, kind, text)
                toast("Yaad hata di")
                refresh()
            } catch (_: Throwable) {
            }
        }
        row.addView(del)
        return row
    }

    private fun learnedRow(item: JSONObject): View {
        val goal = item.optString("goal", "").trim()
        val summary = item.optString("summary", "").trim()
        val ok = item.optBoolean("ok", false)
        val verified = item.optBoolean("verified", false)
        val time = item.optLong("time", 0L)
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(NovaUi.dp(activity, 12), NovaUi.dp(activity, 10), NovaUi.dp(activity, 12), NovaUi.dp(activity, 10))
            background = NovaUi.rounded(activity, Clay.withAlpha(NovaUi.green, 12), 16f, Clay.withAlpha(NovaUi.green, 30), 1f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = NovaUi.dp(activity, 8) }
        }
        val top = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(NovaUi.iconView(activity, if (ok) "check" else "info", 16, if (ok) NovaUi.green else NovaUi.amber))
        top.addView(TextView(activity).apply {
            text = "  " + (if (ok) "Complete" else "Adhoora") + (if (verified) " · verified" else "")
            setTextColor(if (ok) NovaUi.green else NovaUi.amber)
            textSize = 10.5f
            typeface = NovaUi.inter(activity, 700)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (time > 0) {
            top.addView(TextView(activity).apply {
                text = SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(time))
                setTextColor(NovaUi.subtext)
                textSize = 10.5f
                typeface = NovaUi.inter(activity, 400)
            })
        }
        card.addView(top)
        if (goal.isNotEmpty()) {
            card.addView(TextView(activity).apply {
                text = goal
                setTextColor(NovaUi.text)
                textSize = 13.5f
                typeface = NovaUi.inter(activity, 600)
                setPadding(0, NovaUi.dp(activity, 5), 0, 0)
            })
        }
        if (summary.isNotEmpty()) {
            val steps = summary.split(Regex("(?<=[.!?])\\s+|\\n")).map { it.trim() }.filter { it.isNotEmpty() }
            val line = if (steps.size > 1) steps.size.toString() + " steps · " + summary else summary
            card.addView(TextView(activity).apply {
                text = line
                setTextColor(NovaUi.subtext)
                textSize = 12f
                typeface = NovaUi.inter(activity, 400)
                setLineSpacing(NovaUi.dp(activity, 2).toFloat(), 1f)
                setPadding(0, NovaUi.dp(activity, 3), 0, 0)
            })
        }
        return card
    }

    private fun backupButton(text: String, icon: String, tint: Int, onClick: () -> Unit): LinearLayout {
        return LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = NovaUi.ripple(
                activity,
                NovaUi.rounded(activity, Clay.withAlpha(tint, 18), 20f, Clay.withAlpha(tint, 60), 1f)
            )
            layoutParams = LinearLayout.LayoutParams(0, NovaUi.dp(activity, 44), 1f)
            addView(NovaIconView(activity).apply {
                name = icon
                this.tint = tint
            }, LinearLayout.LayoutParams(NovaUi.dp(activity, 17), NovaUi.dp(activity, 17)))
            addView(TextView(activity).apply {
                this.text = text
                textSize = 13f
                setTextColor(tint)
                typeface = NovaUi.inter(activity, 600)
                setPadding(NovaUi.dp(activity, 6), 0, 0, 0)
            })
            setOnClickListener { onClick() }
        }
    }

    private fun weight(left: Int, right: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, NovaUi.dp(activity, 44), 1f).apply {
            leftMargin = NovaUi.dp(activity, left)
            rightMargin = NovaUi.dp(activity, right)
        }

    private fun toggleRow(title: String, desc: String, checked: Boolean, onChange: (Boolean) -> Unit): View {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, NovaUi.dp(activity, 8), 0, NovaUi.dp(activity, 8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val textBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(0, 0, NovaUi.dp(activity, 10), 0)
        }
        textBox.addView(TextView(activity).apply {
            text = title
            setTextColor(NovaUi.text)
            textSize = 14.5f
            typeface = NovaUi.inter(activity, 600)
        })
        textBox.addView(TextView(activity).apply {
            text = desc
            setTextColor(NovaUi.subtext)
            textSize = 12f
            typeface = NovaUi.inter(activity, 400)
            setLineSpacing(NovaUi.dp(activity, 2).toFloat(), 1f)
            setPadding(0, NovaUi.dp(activity, 2), 0, 0)
        })
        row.addView(textBox)
        val sw = Switch(activity).apply {
            isChecked = checked
            buttonTintList = android.content.res.ColorStateList.valueOf(NovaUi.accent)
            setOnCheckedChangeListener { _, value -> onChange(value) }
        }
        row.addView(sw)
        return row
    }

    private fun exportBackup(memories: List<JSONObject>) {
        try {
            val root = JSONObject()
            root.put("app", "nova")
            root.put("version", 1)
            root.put("exported_at", System.currentTimeMillis())
            val memArr = JSONArray()
            for (m in memories) {
                memArr.put(JSONObject().put("text", m.optString("text")).put("kind", m.optString("kind", "fact")))
            }
            root.put("memories", memArr)
            val notes = JSONArray()
            try {
                for (n in NoteStore.all(activity)) notes.put(n.text)
            } catch (_: Throwable) {
            }
            root.put("notes", notes)
            val tasks = JSONArray()
            for (t in AgentStore.memories(activity)) {
                tasks.put(
                    JSONObject()
                        .put("goal", t.optString("goal"))
                        .put("summary", t.optString("summary"))
                        .put("ok", t.optBoolean("ok", false))
                        .put("verified", t.optBoolean("verified", false))
                        .put("time", t.optLong("time", 0L))
                )
            }
            root.put("tasks", tasks)
            val manager = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            if (manager == null) {
                toast("Clipboard available nahi hai")
                return
            }
            manager.setPrimaryClip(ClipData.newPlainText("Nova Backup", root.toString()))
            toast("Backup clipboard me copy ho gaya (" + memArr.length() + " yaadein, " + notes.length() + " notes, " + tasks.length() + " tasks)")
        } catch (t: Throwable) {
            toast("Backup fail: " + (t.message ?: "unknown"))
        }
    }

    private fun importBackup() {
        try {
            val manager = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clip = manager?.primaryClip?.getItemAt(0)?.coerceToText(activity)?.toString().orEmpty().trim()
            if (clip.isEmpty() || !clip.startsWith("{")) {
                toast("Clipboard me Nova backup nahi mila")
                return
            }
            val root = JSONObject(clip)
            val memArr = root.optJSONArray("memories") ?: JSONArray()
            val notesArr = root.optJSONArray("notes") ?: JSONArray()
            val tasksArr = root.optJSONArray("tasks") ?: JSONArray()
            AlertDialog.Builder(activity)
                .setTitle("Backup restore karo?")
                .setMessage(
                    memArr.length().toString() + " yaadein, " + notesArr.length() + " notes aur " +
                        tasksArr.length() + " seekhe tasks add honge. Purani yaadein safe rahengi."
                )
                .setPositiveButton("Restore") { _, _ ->
                    var added = 0
                    try {
                        for (i in 0 until memArr.length()) {
                            val m = memArr.optJSONObject(i) ?: continue
                            val text = m.optString("text").trim()
                            if (text.isNotEmpty()) {
                                MemoryStore.run(activity, "add", text, m.optString("kind", "fact"), "")
                                added++
                            }
                        }
                    } catch (_: Throwable) {
                    }
                    try {
                        for (i in 0 until notesArr.length()) {
                            val text = notesArr.optString(i).trim()
                            if (text.isNotEmpty()) NoteStore.add(activity, text)
                        }
                    } catch (_: Throwable) {
                    }
                    try {
                        for (i in 0 until tasksArr.length()) {
                            val t = tasksArr.optJSONObject(i) ?: continue
                            val goal = t.optString("goal").trim()
                            if (goal.isNotEmpty()) {
                                AgentStore.addMemory(
                                    activity,
                                    goal,
                                    t.optString("summary"),
                                    t.optBoolean("ok", false),
                                    if (t.has("verified")) t.optBoolean("verified", false) else null
                                )
                            }
                        }
                    } catch (_: Throwable) {
                    }
                    toast(added.toString() + " yaadein restore ho gayi")
                    refresh()
                }
                .setNegativeButton("Cancel", null)
                .show()
        } catch (t: Throwable) {
            toast("Restore fail: " + (t.message ?: "invalid backup"))
        }
    }

    private fun toast(message: String) {
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
    }
}
