package com.termux.app.api.file;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.Patterns;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.termux.R;
import com.termux.shared.android.PackageUtils;
import com.termux.shared.data.DataUtils;
import com.termux.shared.data.IntentUtils;
import com.termux.shared.net.uri.UriUtils;
import com.termux.shared.interact.MessageDialogUtils;
import com.termux.shared.net.uri.UriScheme;
import com.termux.shared.termux.interact.TextInputDialogUtils;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.TermuxConstants.TERMUX_APP;
import com.termux.shared.termux.TermuxConstants.TERMUX_APP.TERMUX_SERVICE;
import com.termux.app.TermuxService;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.settings.properties.TermuxAppSharedProperties;
import com.termux.shared.termux.settings.properties.TermuxPropertyConstants;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Callable;
import java.util.regex.Pattern;

public class FileReceiverActivity extends AppCompatActivity {

    static final String TERMUX_RECEIVEDIR = TermuxConstants.TERMUX_FILES_DIR_PATH + "/home/downloads";
    static final String EDITOR_PROGRAM = TermuxConstants.TERMUX_HOME_DIR_PATH + "/bin/termux-file-editor";
    static final String URL_OPENER_PROGRAM = TermuxConstants.TERMUX_HOME_DIR_PATH + "/bin/termux-url-opener";

    // Linux flag on all supported ABIs; OsConstants exposes it only from API 27.
    private static final int O_CLOEXEC = 0x80000;

    private SaveState mSaveState;
    private AlertDialog mSavingDialog;

    private static final String API_TAG = TermuxConstants.TERMUX_APP_NAME + "FileReceiver";

    private static final String LOG_TAG = "FileReceiverActivity";

    static boolean isSharedTextAnUrl(String sharedText) {
        if (sharedText == null || sharedText.isEmpty()) return false;

        return Patterns.WEB_URL.matcher(sharedText).matches()
            || Pattern.matches("magnet:\\?xt=urn:btih:.*?", sharedText);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mSaveState = new ViewModelProvider(this).get(SaveState.class);
        mSaveState.result.observe(this, this::onSaveFinished);
        if (mSaveState.saving) {
            showSavingDialog();
            return;
        }

        final Intent intent = getIntent();
        final String action = intent.getAction();
        final String type = intent.getType();
        final String scheme = intent.getScheme();

        Logger.logVerbose(LOG_TAG, "Intent Received:\n" + IntentUtils.getIntentString(intent));

        final String sharedTitle = IntentUtils.getStringExtraIfSet(intent, Intent.EXTRA_TITLE, null);

        if (Intent.ACTION_SEND.equals(action) && type != null) {
            final String sharedText = intent.getStringExtra(Intent.EXTRA_TEXT);
            final Uri sharedUri = intent.getParcelableExtra(Intent.EXTRA_STREAM);

            if (sharedUri != null) {
                handleContentUri(sharedUri, sharedTitle);
            } else if (sharedText != null) {
                if (isSharedTextAnUrl(sharedText)) {
                    handleUrlAndFinish(sharedText);
                } else {
                    String subject = IntentUtils.getStringExtraIfSet(intent, Intent.EXTRA_SUBJECT, null);
                    if (subject == null) subject = sharedTitle;
                    if (subject != null) subject += ".txt";
                    promptNameAndSave(() -> new ByteArrayInputStream(sharedText.getBytes(StandardCharsets.UTF_8)), subject);
                }
            } else {
                showErrorDialogAndQuit("Send action without content - nothing to save.");
            }
        } else {
            Uri dataUri = intent.getData();

            if (dataUri == null) {
                showErrorDialogAndQuit("Data uri not passed.");
                return;
            }

            if (UriScheme.SCHEME_CONTENT.equals(scheme)) {
                handleContentUri(dataUri, sharedTitle);
            } else if (UriScheme.SCHEME_FILE.equals(scheme)) {
                Logger.logVerbose(LOG_TAG, "uri: \"" + dataUri + "\", path: \"" + dataUri.getPath() + "\", fragment: \"" + dataUri.getFragment() + "\"");

                // Get full path including fragment (anything after last "#")
                String path = UriUtils.getUriFilePathWithFragment(dataUri);
                if (DataUtils.isNullOrEmpty(path)) {
                    showErrorDialogAndQuit("File path from data uri is null, empty or invalid.");
                    return;
                }

                File file = new File(path);
                promptNameAndSave(() -> new FileInputStream(file), file.getName());
            } else {
                showErrorDialogAndQuit("Unable to receive any file or URL.");
            }
        }
    }

    void showErrorDialogAndQuit(String message) {
        MessageDialogUtils.showMessage(this,
            API_TAG, message,
            null, (dialog, which) -> finish(),
            null, null,
            dialog -> finish());
    }

    void handleContentUri(@NonNull final Uri uri, String subjectFromIntent) {
        ContentResolver resolver = getApplicationContext().getContentResolver();
        new Thread(() -> {
            try {
                Logger.logVerbose(LOG_TAG, "uri: \"" + uri + "\", path: \"" + uri.getPath() + "\", fragment: \"" + uri.getFragment() + "\"");

                String attachmentFileName = null;

                String[] projection = new String[]{OpenableColumns.DISPLAY_NAME};
                try (Cursor c = resolver.query(uri, projection, null, null, null)) {
                    if (c != null && c.moveToFirst()) {
                        final int fileNameColumnId = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                        if (fileNameColumnId >= 0) attachmentFileName = c.getString(fileNameColumnId);
                    }
                }

                if (attachmentFileName == null) attachmentFileName = subjectFromIntent;
                if (attachmentFileName == null) attachmentFileName = UriUtils.getUriFileBasename(uri, true);

                String name = attachmentFileName;
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) promptNameAndSave(() -> resolver.openInputStream(uri), name);
                });
            } catch (Exception e) {
                Logger.logStackTraceWithMessage(LOG_TAG, "handleContentUri(uri=" + uri + ") failed", e);
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed())
                        showErrorDialogAndQuit("Unable to handle shared content:\n\n" + e.getMessage());
                });
            }
        }, "Termux shared file name").start();
    }

    void promptNameAndSave(Callable<InputStream> openSource, String attachmentFileName) {
        TextInputDialogUtils.textInput(this, R.string.title_file_received, attachmentFileName,
            R.string.action_file_received_edit, text -> startSave(openSource, text, true),
            R.string.action_file_received_open_directory, text -> startSave(openSource, text, false),
            android.R.string.cancel, text -> finish(), dialog -> {
                if (!mSaveState.saving) finish();
            });
    }

    private void startSave(Callable<InputStream> openSource, String name, boolean edit) {
        if (mSaveState.saving || isFinishing() || isDestroyed()) return;
        mSaveState.save(openSource, name, new File(TERMUX_RECEIVEDIR), edit);
        showSavingDialog();
    }

    private void showSavingDialog() {
        mSavingDialog = new MaterialAlertDialogBuilder(this)
            .setMessage(R.string.msg_saving_shared_file).setCancelable(false).show();
    }

    private void onSaveFinished(SaveResult result) {
        if (isFinishing() || isDestroyed()) return;
        if (mSavingDialog != null) mSavingDialog.dismiss();
        if (result.error != null) {
            showErrorDialogAndQuit("Error saving file:\n\n" + result.error.getMessage());
            return;
        }

        Intent executeIntent = new Intent(TERMUX_SERVICE.ACTION_SERVICE_EXECUTE);
        executeIntent.setClass(this, TermuxService.class);
        if (result.edit) {
            File editorProgramFile = new File(EDITOR_PROGRAM);
            if (!editorProgramFile.isFile()) {
                showErrorDialogAndQuit("The following file does not exist:\n$HOME/bin/termux-file-editor\n\n"
                    + "Create this file as a script or a symlink - it will be called with the received file as only argument.");
                return;
            }

            //noinspection ResultOfMethodCallIgnored
            editorProgramFile.setExecutable(true);
            executeIntent.setData(UriUtils.getFileUri(EDITOR_PROGRAM));
            executeIntent.putExtra(TERMUX_SERVICE.EXTRA_ARGUMENTS, new String[]{result.file.getAbsolutePath()});
        } else {
            executeIntent.putExtra(TERMUX_SERVICE.EXTRA_WORKDIR, TERMUX_RECEIVEDIR);
        }
        startService(executeIntent);
        finish();
    }

    @Override
    protected void onDestroy() {
        if (mSavingDialog != null) mSavingDialog.dismiss();
        super.onDestroy();
    }

    public static class SaveState extends ViewModel {
        final MutableLiveData<SaveResult> result = new MutableLiveData<>();
        boolean saving;

        void save(Callable<InputStream> openSource, String name, File receiveDir, boolean edit) {
            saving = true;
            new Thread(() -> {
                File saved;
                try (InputStream source = openSource.call()) {
                    saved = saveStreamWithName(source, name, receiveDir);
                } catch (Exception e) {
                    Logger.logStackTraceWithMessage(LOG_TAG, "Error saving file", e);
                    result.postValue(new SaveResult(null, edit, e));
                    return;
                }
                result.postValue(new SaveResult(saved, edit, null));
            }, "Termux shared file copy").start();
        }
    }

    static class SaveResult {
        final File file;
        final boolean edit;
        final Exception error;

        SaveResult(File file, boolean edit, Exception error) {
            this.file = file;
            this.edit = edit;
            this.error = error;
        }
    }

    static File saveStreamWithName(InputStream in, String attachmentFileName, File receiveDir) throws IOException {
        if (attachmentFileName == null || attachmentFileName.isEmpty() ||
            attachmentFileName.equals(".") || attachmentFileName.equals("..") ||
            attachmentFileName.indexOf('/') >= 0 || attachmentFileName.indexOf('\\') >= 0 ||
            attachmentFileName.indexOf('\0') >= 0) {
            throw new IOException("Enter a file name without a folder path.");
        }
        if (in == null) throw new IOException("The shared content could not be opened.");
        if (!receiveDir.isDirectory() && !receiveDir.mkdirs()) {
            throw new IOException("Cannot create directory: " + receiveDir.getAbsolutePath());
        }

        File directory = receiveDir.getCanonicalFile();
        File outFile = new File(directory, attachmentFileName);
        if (!directory.equals(outFile.getCanonicalFile().getParentFile()))
            throw new IOException("The file must stay inside the downloads folder.");
        if (outFile.exists()) throw new IOException("A file with this name already exists. Choose another name.");

        FileDescriptor descriptor;
        try {
            // Exclusive creation also refuses symlinks and files created after the checks above.
            descriptor = Os.open(outFile.getPath(), OsConstants.O_WRONLY | OsConstants.O_CREAT |
                OsConstants.O_EXCL | OsConstants.O_NOFOLLOW | O_CLOEXEC, 0600);
        } catch (ErrnoException e) {
            throw new IOException("Could not create the file. Choose an unused file name.", e);
        }
        try {
            try (FileOutputStream output = new FileOutputStream(descriptor)) {
                byte[] buffer = new byte[4096];
                int readBytes;
                while ((readBytes = in.read(buffer)) != -1) {
                    output.write(buffer, 0, readBytes);
                }
            } finally {
                // FileOutputStream(FileDescriptor) does not own its descriptor on Android.
                try {
                    if (descriptor.valid()) Os.close(descriptor);
                } catch (ErrnoException e) {
                    throw new IOException("Error closing the download.", e);
                }
            }
        } catch (IOException | RuntimeException e) {
            if (!outFile.delete()) Logger.logWarn(LOG_TAG, "Could not remove incomplete download");
            throw e;
        }
        return outFile;
    }

    void handleUrlAndFinish(final String url) {
        final File urlOpenerProgramFile = new File(URL_OPENER_PROGRAM);
        if (!urlOpenerProgramFile.isFile()) {
            showErrorDialogAndQuit("The following file does not exist:\n$HOME/bin/termux-url-opener\n\n"
                + "Create this file as a script or a symlink - it will be called with the shared URL as the first argument.");
            return;
        }

        // Do this for the user if necessary:
        //noinspection ResultOfMethodCallIgnored
        urlOpenerProgramFile.setExecutable(true);

        final Uri urlOpenerProgramUri = UriUtils.getFileUri(URL_OPENER_PROGRAM);

        Intent executeIntent = new Intent(TERMUX_SERVICE.ACTION_SERVICE_EXECUTE, urlOpenerProgramUri);
        executeIntent.setClass(FileReceiverActivity.this, TermuxService.class);
        executeIntent.putExtra(TERMUX_SERVICE.EXTRA_ARGUMENTS, new String[]{url});
        startService(executeIntent);
        finish();
    }

    /**
     * Update {@link TERMUX_APP#FILE_SHARE_RECEIVER_ACTIVITY_CLASS_NAME} component state depending on
     * {@link TermuxPropertyConstants#KEY_DISABLE_FILE_SHARE_RECEIVER} value and
     * {@link TERMUX_APP#FILE_VIEW_RECEIVER_ACTIVITY_CLASS_NAME} component state depending on
     * {@link TermuxPropertyConstants#KEY_DISABLE_FILE_VIEW_RECEIVER} value.
     */
    public static void updateFileReceiverActivityComponentsState(@NonNull Context context) {
        new Thread() {
            @Override
            public void run() {
                TermuxAppSharedProperties properties = TermuxAppSharedProperties.getProperties();

                String errmsg;
                boolean state;

                state = !properties.isFileShareReceiverDisabled();
                Logger.logVerbose(LOG_TAG, "Setting " + TERMUX_APP.FILE_SHARE_RECEIVER_ACTIVITY_CLASS_NAME + " component state to " + state);
                errmsg = PackageUtils.setComponentState(context,TermuxConstants.TERMUX_PACKAGE_NAME,
                    TERMUX_APP.FILE_SHARE_RECEIVER_ACTIVITY_CLASS_NAME,
                    state, null, false, false);
                if (errmsg != null)
                    Logger.logError(LOG_TAG, errmsg);

                state = !properties.isFileViewReceiverDisabled();
                Logger.logVerbose(LOG_TAG, "Setting " + TERMUX_APP.FILE_VIEW_RECEIVER_ACTIVITY_CLASS_NAME + " component state to " + state);
                errmsg = PackageUtils.setComponentState(context,TermuxConstants.TERMUX_PACKAGE_NAME,
                    TERMUX_APP.FILE_VIEW_RECEIVER_ACTIVITY_CLASS_NAME,
                    state, null, false, false);
                if (errmsg != null)
                    Logger.logError(LOG_TAG, errmsg);

            }
        }.start();
    }

}
