package org.evdemon.texttunes

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView

/**
 * The only screen with a text box. Kept separate so the main list screens contain no
 * editable field (the Flip 2's keypad input shows its "abc" bar whenever one is present).
 * Type a query, press OK; the query is returned to MainActivity.
 */
class SearchActivity : Activity() {

    companion object {
        const val EXTRA_TITLE = "title"
        const val EXTRA_FILTER = "filter"
        const val EXTRA_QUERY = "query"
    }

    private lateinit var box: EditText
    private var done = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_search)
        findViewById<TextView>(R.id.searchTitle).text = intent.getStringExtra(EXTRA_TITLE) ?: "Search"
        box = findViewById(R.id.searchBox)

        box.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) { submit(); true } else false
        }
        // The Flip 2's OK key arrives as DPAD_CENTER, which an EditText ignores
        box.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_UP &&
                (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)
            ) {
                submit(); true
            } else {
                false
            }
        }
        box.requestFocus()
    }

    private fun submit() {
        if (done) return
        val query = box.text.toString().trim()
        if (query.isEmpty()) return
        done = true
        setResult(
            RESULT_OK,
            Intent()
                .putExtra(EXTRA_QUERY, query)
                .putExtra(EXTRA_FILTER, intent.getStringExtra(EXTRA_FILTER))
        )
        finish()
    }
}
