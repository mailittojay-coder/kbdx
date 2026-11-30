package com.kdbxvault.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.widget.CheckBox
import android.widget.SeekBar
import android.widget.TextView
import com.kdbxvault.Prefs
import com.kdbxvault.core.PasswordGenerator

/** KeePassX's password generator: length slider, character classes, entropy readout. */
object GeneratorDialog {

    fun show(context: Context, useLabel: String = "Use", onUse: (String) -> Unit) {
        val box = context.vertical(20)
        val output = box.text("", 20f).apply {
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            setTextIsSelectable(false)
            setPadding(0, context.dp(8), 0, context.dp(8))
        }
        val strength = box.text("", 13f, secondary = true).apply { gravity = Gravity.CENTER }
        box.divider()

        val lengthLabel = box.label("LENGTH: ${Prefs.genLength}")
        val seek = SeekBar(context).apply {
            max = 124 // 4..128
            progress = Prefs.genLength - 4
        }
        box.addView(seek, matchWrap())

        lateinit var regenerate: () -> Unit
        fun cb(label: String, value: Boolean, save: (Boolean) -> Unit): CheckBox =
            box.check(label, value) { save(it); regenerate() }

        box.label("CHARACTER TYPES")
        cb("Upper case  A–Z", Prefs.genUpper) { Prefs.genUpper = it }
        cb("Lower case  a–z", Prefs.genLower) { Prefs.genLower = it }
        cb("Numbers  0–9", Prefs.genDigits) { Prefs.genDigits = it }
        cb("Special characters  !\"#$%…", Prefs.genSpecial) { Prefs.genSpecial = it }
        box.label("OPTIONS")
        cb("Exclude look-alike characters (l I 1 O 0…)", Prefs.genExcludeLookAlike) { Prefs.genExcludeLookAlike = it }
        cb("Pick characters from every group", Prefs.genEveryGroup) { Prefs.genEveryGroup = it }

        var current = ""
        regenerate = {
            val o = PasswordGenerator.Options(
                length = Prefs.genLength,
                upper = Prefs.genUpper,
                lower = Prefs.genLower,
                digits = Prefs.genDigits,
                special = Prefs.genSpecial,
                excludeLookAlike = Prefs.genExcludeLookAlike,
                everyGroup = Prefs.genEveryGroup,
            )
            current = PasswordGenerator.generate(o)
            output.text = current.ifEmpty { "Select at least one character type" }
            val bits = PasswordGenerator.entropyBits(o)
            strength.text = "Entropy: $bits bits · ${PasswordGenerator.strengthLabel(bits)}"
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                Prefs.genLength = p + 4
                lengthLabel.text = "LENGTH: ${p + 4}"
                regenerate()
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        regenerate()

        val dlg = AlertDialog.Builder(context)
            .setTitle("Password generator")
            .setView(context.scroll(box))
            .setPositiveButton(useLabel, null)
            .setNeutralButton("Regenerate", null)
            .setNegativeButton("Cancel", null)
            .show()
        // Override so "Regenerate" doesn't close the dialog.
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { regenerate() }
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (current.isNotEmpty()) {
                onUse(current)
                dlg.dismiss()
            }
        }
        output.setOnClickListener { regenerate() }
    }
}
