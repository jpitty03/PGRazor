package dev.pgrazor;

import android.widget.EditText;

/** Plain text and cursor only. Never retain the field, IME spans or its activity. */
final class SearchDraft {
    private final String text;
    private final int start,end;
    private final boolean focused;

    SearchDraft(EditText field) {
        text=field.getText().toString();
        start=field.getSelectionStart();
        end=field.getSelectionEnd();
        focused=field.hasFocus();
    }

    void restore(EditText field) {
        field.setText(text);
        if(focused)field.requestFocus();
        if(start>=0 && end>=0)field.setSelection(Math.min(start,field.length()),Math.min(end,field.length()));
    }
}
