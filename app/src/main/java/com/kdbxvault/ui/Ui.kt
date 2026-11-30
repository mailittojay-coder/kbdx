package com.kdbxvault.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.concurrent.Executors

/** Tiny helpers for building framework views in code (no XML layouts, no AndroidX). */

private val mainHandler = Handler(Looper.getMainLooper())
private val background = Executors.newCachedThreadPool()

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

fun Context.toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

fun runOnMain(block: () -> Unit) {
    if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
}

fun postDelayed(ms: Long, block: Runnable) = mainHandler.postDelayed(block, ms)
fun cancelPosted(block: Runnable) = mainHandler.removeCallbacks(block)

/** Runs [work] on a background thread, then [done] on the UI thread with the result. */
fun <T> Activity.async(work: () -> T, done: (Result<T>) -> Unit) {
    background.execute {
        val r = runCatching(work)
        runOnMain { if (!isDestroyed) done(r) }
    }
}

fun Context.themeColor(attr: Int): Int {
    val tv = TypedValue()
    theme.resolveAttribute(attr, tv, true)
    return if (tv.resourceId != 0) getColor(tv.resourceId) else tv.data
}

fun Context.vertical(padding: Int = 16, block: LinearLayout.() -> Unit = {}): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val p = dp(padding)
        setPadding(p, p, p, p)
        block()
    }

fun Context.horizontal(block: LinearLayout.() -> Unit = {}): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        block()
    }

fun Context.scroll(child: View): ScrollView = ScrollView(this).apply {
    isFillViewport = true
    addView(child)
}

fun matchWrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
fun wrapWrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
fun weight1() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)

fun LinearLayout.text(
    s: CharSequence,
    sizeSp: Float = 16f,
    bold: Boolean = false,
    secondary: Boolean = false,
    params: LinearLayout.LayoutParams = matchWrap(),
): TextView {
    val tv = TextView(context).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        if (secondary) alpha = 0.7f
    }
    addView(tv, params)
    return tv
}

fun LinearLayout.label(s: String): TextView = text(s, 13f, bold = true, secondary = true).apply {
    setPadding(0, context.dp(12), 0, context.dp(2))
}

fun LinearLayout.edit(
    hint: String,
    value: String = "",
    password: Boolean = false,
    multiLine: Boolean = false,
    params: LinearLayout.LayoutParams = matchWrap(),
): EditText {
    val et = EditText(context).apply {
        this.hint = hint
        setText(value)
        inputType = when {
            password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            multiLine -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        if (password) {
            typeface = Typeface.MONOSPACE
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        if (multiLine) {
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
        } else {
            isSingleLine = true
        }
    }
    addView(et, params)
    return et
}

/** Toggle an EditText between hidden (dots) and visible password. */
fun EditText.setPasswordVisible(visible: Boolean) {
    val sel = selectionEnd
    inputType = InputType.TYPE_CLASS_TEXT or if (visible)
        InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
    else InputType.TYPE_TEXT_VARIATION_PASSWORD
    typeface = Typeface.MONOSPACE
    if (sel >= 0) setSelection(sel.coerceAtMost(text.length))
}

fun LinearLayout.button(s: String, params: LinearLayout.LayoutParams = matchWrap(), onClick: () -> Unit): Button {
    val b = Button(context).apply {
        text = s
        setOnClickListener { onClick() }
    }
    addView(b, params)
    return b
}

fun LinearLayout.iconButton(iconRes: Int, description: String, onClick: () -> Unit): ImageButton {
    val b = ImageButton(context).apply {
        setImageResource(iconRes)
        contentDescription = description
        background = null
        val p = context.dp(10)
        setPadding(p, p, p, p)
        setOnClickListener { onClick() }
        setOnLongClickListener { context.toast(description); true }
    }
    addView(b, wrapWrap())
    return b
}

fun LinearLayout.check(s: String, checked: Boolean, onChange: (Boolean) -> Unit = {}): CheckBox {
    val cb = CheckBox(context).apply {
        text = s
        isChecked = checked
        setOnCheckedChangeListener { _, c -> onChange(c) }
    }
    addView(cb, matchWrap())
    return cb
}

fun LinearLayout.divider() {
    val v = View(context).apply { setBackgroundColor(0x33888888) }
    addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply {
        topMargin = context.dp(8); bottomMargin = context.dp(8)
    })
}

fun Context.confirm(title: String, message: String, yes: String = "OK", onYes: () -> Unit) {
    AlertDialog.Builder(this)
        .setTitle(title)
        .setMessage(message)
        .setPositiveButton(yes) { _, _ -> onYes() }
        .setNegativeButton("Cancel", null)
        .show()
}

fun Context.alert(title: String, message: String) {
    AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("OK", null).show()
}

/** Single text input dialog. */
fun Context.prompt(title: String, hint: String, initial: String = "", onOk: (String) -> Unit) {
    val box = vertical(20)
    val et = box.edit(hint, initial)
    AlertDialog.Builder(this)
        .setTitle(title)
        .setView(box)
        .setPositiveButton("OK") { _, _ -> onOk(et.text.toString()) }
        .setNegativeButton("Cancel", null)
        .show()
    et.requestFocus()
}

private val dateFormat = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)

fun Instant?.pretty(): String =
    this?.atZone(ZoneId.systemDefault())?.format(dateFormat) ?: "—"
