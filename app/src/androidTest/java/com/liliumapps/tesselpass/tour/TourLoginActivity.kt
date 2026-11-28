package com.liliumapps.tesselpass.tour

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.autofill.AutofillManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** A plain sign-in form in another package, so Tessel Pass's autofill treats it as an app. */
class TourLoginActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (24 * resources.displayMetrics.density).toInt()
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        layout.addView(TextView(this).apply { text = "Sign in to Tour App"; textSize = 24f })
        layout.addView(EditText(this).apply {
            id = USERNAME
            hint = "Username"
            setAutofillHints(View.AUTOFILL_HINT_USERNAME)
            inputType = InputType.TYPE_CLASS_TEXT
        })
        layout.addView(EditText(this).apply {
            id = PASSWORD
            hint = "Password"
            setAutofillHints(View.AUTOFILL_HINT_PASSWORD)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        })
        layout.addView(Button(this).apply {
            text = "Sign in"
            setOnClickListener {
                // Signing in: tell autofill the form is done, so it offers to save.
                getSystemService(AutofillManager::class.java)?.commit()
                finish()
            }
        })
        setContentView(layout)
    }

    companion object {
        const val USERNAME = 0x7f0a0001
        const val PASSWORD = 0x7f0a0002
    }
}
