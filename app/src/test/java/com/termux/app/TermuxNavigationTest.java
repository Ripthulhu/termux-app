package com.termux.app;

import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.core.graphics.Insets;
import androidx.core.view.GravityCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.drawerlayout.widget.DrawerLayout;

import com.termux.R;
import com.termux.app.terminal.TermuxSessionsListViewController;
import com.termux.shared.shell.command.ExecutionCommand;
import com.termux.shared.termux.shell.TermuxShellManager;
import com.termux.shared.termux.shell.command.runner.terminal.TermuxSession;
import com.termux.terminal.TerminalSession;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;
import java.util.Arrays;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {28, 30, 33})
public class TermuxNavigationTest {

    @Test
    @Config(sdk = 30)
    public void rejectedInputIsExplainedForTheVisibleTerminal() {
        android.app.Application app = org.robolectric.RuntimeEnvironment.getApplication();
        shadowOf(app).declareComponentUnbindable(new android.content.ComponentName(app, TermuxService.class));
        TermuxActivity activity = Robolectric.buildActivity(TermuxActivity.class).create().get();
        TerminalSession terminal = new TerminalSession("/system/bin/sh", "/", new String[0], new String[0], 100, null);
        ReflectionHelpers.setField(activity.getTerminalView(), "mTermSession", terminal);
        ReflectionHelpers.setField(activity, "mIsVisible", true);
        activity.getTermuxTerminalSessionClient().onInputRejected(terminal);
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertEquals(activity.getString(R.string.msg_terminal_input_busy),
            ((TextView) activity.findViewById(com.google.android.material.R.id.snackbar_text)).getText().toString());
    }

    @Test
    @Config(sdk = 30)
    public void recycledSessionRowsClearOldNamesAndExitStatus() {
        TermuxActivity activity = Robolectric.buildActivity(TermuxActivity.class).create().get();
        TerminalSession terminal = new TerminalSession("/system/bin/sh", "/", new String[0], new String[0], 100, null);
        TermuxSession session = ReflectionHelpers.callConstructor(TermuxSession.class,
            ClassParameter.from(TerminalSession.class, terminal),
            ClassParameter.from(ExecutionCommand.class, new ExecutionCommand()),
            ClassParameter.from(TermuxSession.TermuxSessionClient.class, null),
            ClassParameter.from(boolean.class, false));
        terminal.mSessionName = "Codex";
        TermuxSessionsListViewController adapter = new TermuxSessionsListViewController(activity, Arrays.asList(session));
        View row = adapter.getView(0, null, new FrameLayout(activity));
        assertEquals("Codex", ((TextView) row.findViewById(R.id.session_title)).getText().toString());
        terminal.mSessionName = null;
        ReflectionHelpers.setField(terminal, "mShellPid", -1);
        ReflectionHelpers.setField(terminal, "mShellExitStatus", 7);
        adapter.getView(0, row, new FrameLayout(activity));
        assertEquals(activity.getString(R.string.session_numbered_title, 1),
            ((TextView) row.findViewById(R.id.session_title)).getText().toString());
        assertEquals(activity.getString(R.string.session_exited, 7),
            ((TextView) row.findViewById(R.id.session_subtitle)).getText().toString());
    }

    @Test
    @Config(sdk = 30)
    public void resumeExplainsHowToRecoverWhenCodexIsNotInstalled() {
        TermuxActivity activity = Robolectric.buildActivity(TermuxActivity.class).create().get();
        activity.findViewById(R.id.resume_codex_button).performClick();
        assertEquals(activity.getString(R.string.msg_codex_not_installed),
            ((TextView) ShadowDialog.getLatestDialog().findViewById(android.R.id.message)).getText());
    }

    @Test
    @Config(sdk = 30)
    public void codexShortcutAndResumeReuseTheSameLiveTerminalRegardlessOfItsName() {
        TermuxService service = Robolectric.buildService(TermuxService.class).get();
        TermuxShellManager manager = new TermuxShellManager(service);
        ReflectionHelpers.setField(service, "mShellManager", manager);
        TerminalSession terminal = new TerminalSession("/system/bin/sh", "/", new String[0], new String[0], 100, null);
        terminal.mSessionName = "Renamed";
        TermuxSession existing = ReflectionHelpers.callConstructor(TermuxSession.class,
            ClassParameter.from(TerminalSession.class, terminal),
            ClassParameter.from(ExecutionCommand.class, new ExecutionCommand()),
            ClassParameter.from(TermuxSession.TermuxSessionClient.class, service),
            ClassParameter.from(boolean.class, false));
        manager.mTermuxSessions.add(existing);
        ReflectionHelpers.setField(service, "mCodexSession", existing);

        ExecutionCommand shortcut = new ExecutionCommand(1, TermuxService.CODEX_SHORTCUT, null,
            null, "/", ExecutionCommand.Runner.TERMINAL_SESSION.getName(), false);
        shortcut.isPluginExecutionCommand = true;
        manager.mPendingPluginExecutionCommands.add(shortcut);
        assertSame(existing, service.createTermuxSession(shortcut));
        assertTrue(manager.mPendingPluginExecutionCommands.isEmpty());

        ExecutionCommand resume = new ExecutionCommand(2, TermuxService.CODEX_EXECUTABLE, new String[]{"resume", "--all"},
            null, "/", ExecutionCommand.Runner.TERMINAL_SESSION.getName(), false);
        assertSame(existing, service.createTermuxSession(resume));
        assertEquals(1, service.getTermuxSessionsSize());

        resume.arguments = new String[]{"resume", "conversation-id"};
        assertFalse(TermuxService.isCodexLaunch(resume));
        ReflectionHelpers.setField(terminal, "mShellPid", -1);
        assertNull(service.getRunningCodexSession());
    }

    @Test
    @Config(sdk = 30)
    public void exitedCodexCanBeReplacedAtTheSessionLimit() {
        TermuxService service = Robolectric.buildService(TermuxService.class).create().get();
        TermuxShellManager manager = new TermuxShellManager(service);
        ReflectionHelpers.setField(service, "mShellManager", manager);
        for (int i = 0; i < 7; i++)
            assertTrue(service.createTermuxSession("/system/bin/sh", null, null, "/", false, null) != null);
        TermuxSession old = service.createTermuxSession(TermuxService.CODEX_EXECUTABLE,
            new String[]{"resume", "--all"}, null, "/", false, "Codex");
        assertEquals(8, service.getTermuxSessionsSize());
        assertFalse(service.canAddSession(true));
        ReflectionHelpers.setField(old.getTerminalSession(), "mShellPid", -1);
        assertFalse(service.canAddSession(false));
        assertTrue(service.canAddSession(true));

        TermuxSession resumed = service.createTermuxSession(TermuxService.CODEX_EXECUTABLE,
            new String[]{"resume", "--all"}, null, "/", false, "Codex");
        assertFalse(manager.mTermuxSessions.contains(old));
        assertEquals(8, service.getTermuxSessionsSize());
        assertSame(resumed.getTerminalSession(), service.getRunningCodexSession());
    }

    @Test
    public void sessionsButtonOpensDrawerWithoutEnablingEdgeSwipe() {
        TermuxActivity activity = Robolectric.buildActivity(TermuxActivity.class).create().get();
        DrawerLayout drawer = activity.getDrawer();
        activity.findViewById(R.id.sessions_button).performClick();
        assertTrue(drawer.isDrawerVisible(GravityCompat.START));
        activity.mTermuxTerminalViewClient.copyModeChanged(true);
        assertFalse(activity.findViewById(R.id.sessions_button).isEnabled());
        activity.mTermuxTerminalViewClient.copyModeChanged(false);
        assertTrue(activity.findViewById(R.id.sessions_button).isEnabled());
        assertEquals(DrawerLayout.LOCK_MODE_LOCKED_CLOSED, drawer.getDrawerLockMode(GravityCompat.START));

        activity.findViewById(R.id.close_sessions_button).performClick();
        assertFalse(drawer.isDrawerOpen(GravityCompat.START));

        drawer.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY));
        drawer.layout(0, 0, 1080, 1920);
        drawer.openDrawer(GravityCompat.START, false);
        assertEquals(DrawerLayout.LOCK_MODE_UNLOCKED, drawer.getDrawerLockMode(GravityCompat.START));
        drawer.closeDrawer(GravityCompat.START, false);
        assertEquals(DrawerLayout.LOCK_MODE_LOCKED_CLOSED, drawer.getDrawerLockMode(GravityCompat.START));
    }

    @Test
    @Config(sdk = 30)
    public void keyboardInsetsReplaceNavigationInsetsAndResetAfterResize() {
        TermuxActivity activity = Robolectric.buildActivity(TermuxActivity.class).create().get();
        View root = activity.getTermuxActivityRootView();
        WindowInsetsCompat.Builder insets = new WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 24, 0, 0))
            .setInsets(WindowInsetsCompat.Type.captionBar(), Insets.of(0, 36, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 24))
            .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(48, 0, 0, 0));

        root.dispatchApplyWindowInsets(insets.setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 300))
            .build().toWindowInsets());
        assertEquals(48, root.getPaddingLeft());
        assertEquals(36, root.getPaddingTop());
        assertEquals(300, root.getPaddingBottom());

        root.dispatchApplyWindowInsets(insets.setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
            .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.NONE).build().toWindowInsets());
        assertEquals(0, root.getPaddingLeft());
        assertEquals(24, root.getPaddingBottom());
    }
}
