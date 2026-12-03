package com.termux.app;

import android.text.InputType;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.TextAttribute;
import android.view.inputmethod.ExtractedText;
import android.view.inputmethod.ExtractedTextRequest;
import android.view.inputmethod.SurroundingText;
import android.view.KeyEvent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.view.autofill.AutofillValue;
import com.termux.app.terminal.io.TerminalToolbarViewPager;

import androidx.preference.SwitchPreferenceCompat;

import com.termux.R;
import com.termux.app.activities.SettingsActivity;
import com.termux.app.fragments.settings.termux.TerminalIOPreferencesFragment;
import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences;
import com.termux.shared.termux.terminal.TermuxTerminalViewClientBase;
import com.termux.shared.termux.terminal.TermuxTerminalSessionClientBase;
import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TerminalSession;
import com.termux.view.TerminalView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class TermuxKeyboardInputTest {
    private TerminalSession prepareTerminal(TerminalView view) {
        TerminalSession session = new TerminalSession("/system/bin/sh", "/", new String[0], new String[0], 100,
            new TermuxTerminalSessionClientBase());
        ReflectionHelpers.setField(session, "mShellPid", 1);
        view.mTermSession = session;
        view.mEmulator = new TerminalEmulator(session, 80, 24, 8, 16, 100, null);
        ReflectionHelpers.setField(session, "mEmulator", view.mEmulator);
        return session;
    }

    private boolean replaceText(InputConnection connection, int start, int end, String text) {
        return ReflectionHelpers.callInstanceMethod(connection, "replaceText",
            ClassParameter.from(int.class, start), ClassParameter.from(int.class, end),
            ClassParameter.from(CharSequence.class, text), ClassParameter.from(int.class, 1),
            ClassParameter.from(TextAttribute.class, null));
    }

    private String readQueuedText(TerminalSession session) {
        byte[] received = new byte[256];
        Object queue = ReflectionHelpers.getField(session, "mTerminalToProcessIOQueue");
        int count = ReflectionHelpers.callInstanceMethod(queue, "read",
            ClassParameter.from(byte[].class, received), ClassParameter.from(boolean.class, false));
        return new String(received, 0, count, StandardCharsets.UTF_8);
    }

    @Test public void textInputIsOptInAndKeepsEnterAndFullscreenBehavior() {
        TermuxActivity activity = Robolectric.buildActivity(TermuxActivity.class).create().get();
        assertFalse(activity.getPreferences().isSoftKeyboardTextInputEnabled());
        EditorInfo info = new EditorInfo();
        activity.getTerminalView().onCreateInputConnection(info);
        assertEquals(InputType.TYPE_NULL, info.inputType);

        activity.getPreferences().setSoftKeyboardTextInputEnabled(true);
        assertTrue(TermuxAppSharedPreferences.build(activity).isSoftKeyboardTextInputEnabled());
        activity.getTerminalView().onCreateInputConnection(info);
        assertEquals(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT |
            InputType.TYPE_TEXT_FLAG_MULTI_LINE, info.inputType);
        assertEquals(0, info.initialSelStart);
        assertEquals(0, info.initialSelEnd);
        assertEquals(EditorInfo.IME_FLAG_NO_FULLSCREEN, info.imeOptions);

        activity.getPreferences().setSoftKeyboardTextInputEnabled(false);
        activity.getTerminalView().onCreateInputConnection(info);
        assertEquals(InputType.TYPE_NULL, info.inputType);
    }

    @Test public void textInputOverridesTheLegacyCharacterModeOnlyWhenEnabled() {
        TermuxActivity activity = Robolectric.buildActivity(TermuxActivity.class).create().get();
        TerminalView view = activity.getTerminalView();
        view.setTerminalViewClient(new TermuxTerminalViewClientBase() {
            @Override public boolean shouldEnforceCharBasedInput() { return true; }
            @Override public boolean shouldUseTextInput() {
                return activity.getPreferences().isSoftKeyboardTextInputEnabled();
            }
        });
        EditorInfo info = new EditorInfo();
        view.onCreateInputConnection(info);
        int legacyType = InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        assertEquals(legacyType, info.inputType);
        activity.getPreferences().setSoftKeyboardTextInputEnabled(true);
        view.onCreateInputConnection(info);
        assertEquals(InputType.TYPE_CLASS_TEXT, info.inputType & InputType.TYPE_MASK_CLASS);
        assertEquals(0, info.inputType & InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        activity.getPreferences().setSoftKeyboardTextInputEnabled(false);
        view.onCreateInputConnection(info);
        assertEquals(legacyType, info.inputType);
    }

    @Test public void settingsSwitchReadsAndWritesTheTerminalPreference() {
        SettingsActivity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();
        TerminalIOPreferencesFragment fragment = new TerminalIOPreferencesFragment();
        activity.getSupportFragmentManager().beginTransaction().replace(R.id.settings, fragment).commitNow();
        SwitchPreferenceCompat preference = fragment.findPreference("soft_keyboard_text_input");
        assertNotNull(preference);
        assertFalse(preference.isChecked());
        preference.setChecked(true);
        assertTrue(TermuxAppSharedPreferences.build(activity).isSoftKeyboardTextInputEnabled());
        preference.setChecked(false);
        assertFalse(TermuxAppSharedPreferences.build(activity).isSoftKeyboardTextInputEnabled());
    }

    @Test public void returningFromSettingsRefreshesTheKeyboardMode() {
        TermuxActivity activity = Robolectric.buildActivity(TermuxActivity.class).create().get();
        activity.getPreferences().setSoftKeyboardTextInputEnabled(true);
        activity.mTermuxTerminalViewClient.onResume();
        assertTrue(ReflectionHelpers.<Boolean>getField(activity.mTermuxTerminalViewClient, "mSoftKeyboardTextInputEnabled"));
        activity.getPreferences().setSoftKeyboardTextInputEnabled(false);
        activity.mTermuxTerminalViewClient.onResume();
        assertFalse(ReflectionHelpers.<Boolean>getField(activity.mTermuxTerminalViewClient, "mSoftKeyboardTextInputEnabled"));
    }

    @Test public void composingTextAppearsImmediatelyAndFinishingDoesNotSendItAgain() {
        TermuxActivity activity = Robolectric.buildActivity(TermuxActivity.class).create().get();
        activity.getPreferences().setSoftKeyboardTextInputEnabled(true);
        TerminalView view = activity.getTerminalView();
        TerminalSession session = prepareTerminal(view);
        InputConnection connection = view.onCreateInputConnection(new EditorInfo());
        connection.setComposingText("teh", 1);
        assertEquals("teh", readQueuedText(session));
        connection.setComposingText("the", 1);
        assertEquals("\u007f\u007fhe", readQueuedText(session));
        connection.commitText("the ", 1);
        connection.finishComposingText();
        assertEquals(" ", readQueuedText(session));

        connection.setComposingText("write", 1);
        connection.setComposingText("write a test", 1);
        connection.commitText("write a test 😀", 1);
        connection.finishComposingText();
        assertEquals("write a test 😀", readQueuedText(session));
        assertEquals("", readQueuedText(session));

        connection.setComposingText("done", 1);
        connection.finishComposingText();
        connection.commitText("\n", 1);
        assertEquals("done\r", readQueuedText(session));
    }

    @Test @Config(sdk = 33) public void modernGboardCorrectionsReplaceTheTypedSuffixInOrder() {
        TermuxActivity activity = Robolectric.buildActivity(TermuxActivity.class).create().get();
        activity.getPreferences().setSoftKeyboardTextInputEnabled(true);
        TerminalView view = activity.getTerminalView();
        TerminalSession session = prepareTerminal(view);
        InputConnection connection = view.onCreateInputConnection(new EditorInfo());
        for (String letter : new String[]{"t", "e", "h"}) connection.commitText(letter, 1);
        assertEquals("teh", readQueuedText(session));
        assertTrue(replaceText(connection, 1, 3, "he "));
        assertEquals("\u007f\u007fhe ", readQueuedText(session));
        assertEquals("the ", connection.getTextBeforeCursor(20, 0).toString());
        assertFalse("Invalid ranges must not edit terminal text", replaceText(connection, 0, 20, "no"));
        assertEquals("", readQueuedText(session));

        connection.commitText("😀", 1);
        readQueuedText(session);
        connection.deleteSurroundingText(1, 0);
        assertEquals("\u007f", readQueuedText(session));
        assertEquals("the ", connection.getTextBeforeCursor(20, 0).toString());
        view.onKeyDown(KeyEvent.KEYCODE_ENTER, new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER));
        assertEquals("", connection.getTextBeforeCursor(20, 0).toString());
        assertFalse("A stale correction cannot reach the next prompt", replaceText(connection, 1, 3, "no"));
        connection.commitText("text", 1);
        view.inputCodePoint(TerminalView.KEY_EVENT_SOURCE_VIRTUAL_KEYBOARD, '/', false, false);
        assertEquals("text/", connection.getTextBeforeCursor(20, 0).toString());
        readQueuedText(session);
        int[] controlReads = {0};
        view.setTerminalViewClient(new TermuxTerminalViewClientBase() {
            @Override public boolean shouldUseTextInput() { return true; }
            @Override public boolean readControlKey() { return controlReads[0]++ == 0; }
        });
        connection.commitText("c", 1);
        assertEquals("\u0003", readQueuedText(session));
        assertEquals(1, controlReads[0]);
        assertEquals("", connection.getTextBeforeCursor(20, 0).toString());
    }

    @Test @Config(sdk = 33) public void keyboardReopeningAndAllContextQueriesKeepTheWholeWord() {
        TermuxActivity activity = Robolectric.buildActivity(TermuxActivity.class).create().get();
        activity.getPreferences().setSoftKeyboardTextInputEnabled(true);
        TerminalView view = activity.getTerminalView();
        TerminalSession session = prepareTerminal(view);
        InputConnection connection = view.onCreateInputConnection(new EditorInfo());
        connection.commitText("it didnt per", 1);
        assertEquals("it didnt per", readQueuedText(session));
        connection.closeConnection();
        EditorInfo reopened = new EditorInfo();
        connection = view.onCreateInputConnection(reopened);
        assertEquals(12, reopened.initialSelStart);
        assertEquals(12, reopened.initialSelEnd);
        assertEquals("it didnt per", reopened.getInitialTextBeforeCursor(50, 0).toString());
        connection.setComposingText("sist", 1);
        assertEquals("sist", readQueuedText(session));
        assertEquals("it didnt persist", connection.getTextBeforeCursor(50, 0).toString());
        SurroundingText surrounding = connection.getSurroundingText(50, 50, 0);
        assertEquals("it didnt persist", surrounding.getText().toString());
        assertEquals(16, surrounding.getSelectionStart());
        assertEquals(16, surrounding.getSelectionEnd());
        assertEquals(0, surrounding.getOffset());
        assertEquals("it didnt persist", connection.takeSnapshot().getSurroundingText().getText().toString());
        assertEquals(12, connection.takeSnapshot().getCompositionStart());
        assertEquals(16, connection.takeSnapshot().getCompositionEnd());
        ExtractedText extracted = connection.getExtractedText(new ExtractedTextRequest(), InputConnection.GET_EXTRACTED_TEXT_MONITOR);
        assertEquals("it didnt persist", extracted.text.toString());
        assertEquals(16, extracted.selectionStart);
        connection.finishComposingText();
        assertEquals("", readQueuedText(session));
    }

    @Test @Config(sdk = 33) public void backspaceAndCursorEditsKeepTheWordVisibleToTheKeyboard() {
        TermuxActivity activity = Robolectric.buildActivity(TermuxActivity.class).create().get();
        activity.getPreferences().setSoftKeyboardTextInputEnabled(true);
        TerminalView view = activity.getTerminalView();
        TerminalSession session = prepareTerminal(view);
        InputConnection connection = view.onCreateInputConnection(new EditorInfo());
        connection.commitText("persix", 1);
        readQueuedText(session);
        view.onKeyDown(KeyEvent.KEYCODE_DEL, new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL));
        assertEquals("\u007f", readQueuedText(session));
        connection.commitText("st", 1);
        assertEquals("st", readQueuedText(session));
        assertEquals("persist", connection.getSurroundingText(50, 50, 0).getText().toString());
        view.onKeyDown(KeyEvent.KEYCODE_DPAD_LEFT, new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT));
        assertEquals("persis", connection.getTextBeforeCursor(50, 0).toString());
        assertEquals("t", connection.getTextAfterCursor(50, 0).toString());
        assertEquals("persist", connection.getSurroundingText(50, 50, 0).getText().toString());
        readQueuedText(session);
        connection.setComposingRegion(0, 7);
        connection.commitText("persists", 1);
        assertEquals("\u001b[Cs", readQueuedText(session));
        assertEquals("persists", connection.getTextBeforeCursor(50, 0).toString());
    }

    @Test @Config(sdk = 33) public void leavingTheKnownTextResetsKeyboardContext() {
        TermuxActivity activity = Robolectric.buildActivity(TermuxActivity.class).create().get();
        activity.getPreferences().setSoftKeyboardTextInputEnabled(true);
        TerminalView view = activity.getTerminalView();
        TerminalSession session = prepareTerminal(view);
        InputConnection connection = view.onCreateInputConnection(new EditorInfo());

        for (int key : new int[]{KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_MOVE_END, KeyEvent.KEYCODE_DPAD_RIGHT}) {
            ((ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE))
                .setPrimaryClip(ClipData.newPlainText("test", "echo hello "));
            activity.mTermuxTerminalViewClient.doPaste();
            connection.commitText("xyz", 1);
            assertEquals("echo hello xyz", readQueuedText(session));

            view.onKeyDown(key, new KeyEvent(KeyEvent.ACTION_DOWN, key));
            readQueuedText(session);
            assertEquals("", connection.getSurroundingText(50, 50, 0).getText().toString());
            connection.commitText("a", 1);
            assertEquals("a", readQueuedText(session));
        }
    }

    @Test @Config(sdk = 33) public void aFullQueueRejectsTheWholeCorrectionAndKeepsTheOriginalContext() {
        TermuxActivity activity = Robolectric.buildActivity(TermuxActivity.class).create().get();
        activity.getPreferences().setSoftKeyboardTextInputEnabled(true);
        TerminalView view = activity.getTerminalView();
        TerminalSession session = prepareTerminal(view);
        InputConnection connection = view.onCreateInputConnection(new EditorInfo());
        connection.commitText("teh", 1);
        assertEquals("teh", readQueuedText(session));

        byte[] pending = new byte[1024 * 1024 - 2];
        Arrays.fill(pending, (byte) 'x');
        session.write(pending, 0, pending.length);
        connection.beginBatchEdit();
        connection.deleteSurroundingText(2, 0);
        connection.commitText("he", 1);
        connection.endBatchEdit();

        byte[] actual = new byte[1024 * 1024];
        Object queue = ReflectionHelpers.getField(session, "mTerminalToProcessIOQueue");
        int count = ReflectionHelpers.callInstanceMethod(queue, "read",
            ClassParameter.from(byte[].class, actual), ClassParameter.from(boolean.class, false));
        assertArrayEquals(pending, Arrays.copyOf(actual, count));
        assertEquals("teh", connection.getTextBeforeCursor(50, 0).toString());
        assertTrue(replaceText(connection, 1, 3, "he"));
        assertEquals("\u007f\u007fhe", readQueuedText(session));
        assertEquals("the", connection.getTextBeforeCursor(50, 0).toString());
    }

    @Test @Config(sdk = 33) public void aBatchUsesOneConsistentEditorAndSupportsCorrectionsEarlierInTheInput() {
        TermuxActivity activity = Robolectric.buildActivity(TermuxActivity.class).create().get();
        activity.getPreferences().setSoftKeyboardTextInputEnabled(true);
        TerminalView view = activity.getTerminalView();
        TerminalSession session = prepareTerminal(view);
        InputConnection connection = view.onCreateInputConnection(new EditorInfo());
        connection.beginBatchEdit();
        connection.commitText("the", 1);
        connection.commitText(" cat", 1);
        assertEquals("the cat", connection.getSurroundingText(50, 50, 0).getText().toString());
        assertEquals("the cat", readQueuedText(session));
        view.onKeyDown(KeyEvent.KEYCODE_DEL, new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL));
        assertEquals("\u007f", readQueuedText(session));
        connection.commitText("t", 1);
        assertEquals("t", readQueuedText(session));
        connection.endBatchEdit();
        assertEquals("", readQueuedText(session));
        assertTrue(replaceText(connection, 0, 3, "that"));
        assertEquals("\u007f\u007f\u007f\u007f\u007fat cat\u001b[D\u001b[D\u001b[D\u001b[D", readQueuedText(session));
        assertEquals("that", connection.getTextBeforeCursor(50, 0).toString());
        assertEquals(" cat", connection.getTextAfterCursor(50, 0).toString());
        assertEquals("that cat", connection.getExtractedText(new ExtractedTextRequest(), 0).text.toString());
    }

    @Test public void commandModeRetainsItsOriginalCompositionBehavior() {
        TermuxActivity activity = Robolectric.buildActivity(TermuxActivity.class).create().get();
        TerminalSession session = prepareTerminal(activity.getTerminalView());
        InputConnection connection = activity.getTerminalView().onCreateInputConnection(new EditorInfo());
        connection.setComposingText("teh", 1);
        assertEquals("", readQueuedText(session));
        connection.commitText("the ", 1);
        connection.finishComposingText();
        assertEquals("the ", readQueuedText(session));
    }

    @Test public void externalTextInputClipboardAndAutofillDoNotLeaveStaleCorrectionContext() {
        TermuxActivity activity = Robolectric.buildActivity(TermuxActivity.class).create().get();
        activity.getPreferences().setSoftKeyboardTextInputEnabled(true);
        TerminalView view = activity.getTerminalView();
        TerminalSession session = prepareTerminal(view);
        InputConnection connection = view.onCreateInputConnection(new EditorInfo());
        connection.commitText("old", 1);
        readQueuedText(session);
        EditText input = (EditText) new TerminalToolbarViewPager.PageAdapter(activity, null)
            .instantiateItem(new FrameLayout(activity), 1);
        input.setText("new");
        input.onEditorAction(EditorInfo.IME_ACTION_SEND);
        assertEquals("new", readQueuedText(session));
        assertEquals("", connection.getTextBeforeCursor(50, 0).toString());

        connection.commitText("old", 1);
        readQueuedText(session);
        ((ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE))
            .setPrimaryClip(ClipData.newPlainText("test", "paste"));
        activity.mTermuxTerminalViewClient.doPaste();
        assertEquals("paste", readQueuedText(session));
        assertEquals("", connection.getTextBeforeCursor(50, 0).toString());

        connection.commitText("old", 1);
        readQueuedText(session);
        view.autofill(AutofillValue.forText("filled"));
        assertEquals("filled", readQueuedText(session));
        assertEquals("", connection.getTextBeforeCursor(50, 0).toString());
    }
}
