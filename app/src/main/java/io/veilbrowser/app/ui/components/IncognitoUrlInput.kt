package io.veilbrowser.app.ui.components

import android.graphics.Color as AndroidColor
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Privacy-hardened omnibox input enforcing IME_FLAG_NO_PERSONALIZED_LEARNING
 * so mobile keyboards do not learn or log typed URLs or search queries.
 */
@Composable
fun IncognitoUrlInput(
    text: String,
    hint: String,
    autoFocus: Boolean,
    onSubmit: (String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val textColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val hintColor = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()

    AndroidView(
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp),
        factory = { context ->
            EditText(context).apply {
                setBackgroundColor(AndroidColor.TRANSPARENT)
                setTextColor(textColor)
                setHintTextColor(hintColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                gravity = Gravity.CENTER_VERTICAL
                isSingleLine = true
                maxLines = 1
                this.hint = hint
                // Disable keyboard learning, spellcheck, and autofill suggestions
                inputType = InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_VARIATION_URI or
                    InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                imeOptions = EditorInfo.IME_ACTION_GO or
                    EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or
                    EditorInfo.IME_FLAG_NO_EXTRACT_UI
                importantForAutofill = EditText.IMPORTANT_FOR_AUTOFILL_NO

                setText(text)
                selectAll()

                setOnEditorActionListener { v, actionId, event ->
                    val isEnter = actionId == EditorInfo.IME_ACTION_GO ||
                        actionId == EditorInfo.IME_ACTION_DONE ||
                        actionId == EditorInfo.IME_ACTION_SEARCH ||
                        (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
                    if (isEnter) {
                        val value = v.text.toString().trim()
                        val imm = context.getSystemService(InputMethodManager::class.java)
                        imm?.hideSoftInputFromWindow(v.windowToken, 0)
                        if (value.isNotEmpty()) {
                            onSubmit(value)
                        } else {
                            onCancel()
                        }
                        true
                    } else {
                        false
                    }
                }

                if (autoFocus) {
                    post {
                        requestFocus()
                        selectAll()
                        val imm = context.getSystemService(InputMethodManager::class.java)
                        imm?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
                    }
                }
            }
        },
        update = { editText ->
            editText.setTextColor(textColor)
            editText.setHintTextColor(hintColor)
        }
    )
}
