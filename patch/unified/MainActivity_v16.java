package df.root;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

public class MainActivity extends Activity implements IReporter {

    private static final String TAG = "dfroot";

    private Button btnRun;
    private ScrollView outputScroll;
    private TextView outputView;
    private Spinner spinnerMethod;
    private Spinner spinnerFlavor;
    private Context mDeCtx;
    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final Executor mExec = Executors.newSingleThreadExecutor();
    private int mValidFlavorPos = 0;
    private int mValidMethodPos = 0;

    /* v20: exploit (CVE) selector shown above the manager selector.
     *   143466   -> CVE-2026-143466 (UAR / IPV6_ADDRFORM)
     *   original -> CVE-2026-43284 (DirtyFrag page-cache write, the v18/v19 path) */
    private static final String[] METHOD_IDS    = { null, "143466", "original" };
    private static final String[] METHOD_LABELS = {
            "Select exploit (CVE)",
            "CVE-2026-143466 (UAR / IPV6_ADDRFORM)",
            "CVE-2026-43284 (original / DirtyFrag)"
    };

    /* flavor label -> (id, manager package). Order matches the spinner entries. */
    private static final String[] FLAVOR_IDS    = { null, "v9", "bakasu", "finasu", "nova", "onesu" };
    private static final String[] FLAVOR_LABELS = {
            "Select manager to install",
            "KernelSU",
            "BakaSU",
            "FinaSU",
            "SukiSU Nova",
            "OneSU"
    };
    private static final String[] FLAVOR_MGRS   = {
            null, "me.weishu.kernelsu", "org.bakasu.bakasu", "me.yuki.fina", "com.sukisu.nova",
            "one.su.kernelsu"
    };

    @Override
    public void report(String msg) {
        Log.i(TAG, msg.trim());
        mMain.post(() -> {
            outputView.append(msg);
            outputScroll.post(() -> outputScroll.fullScroll(View.FOCUS_DOWN));
        });
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mDeCtx = createDeviceProtectedStorageContext();
        setContentView(R.layout.activity_main);

        /*
         * v16: the Settings page was removed from the UI on purpose.
         * Those three switches (boot autostart / auto soft reboot / disable KSU
         * modules) are exactly the ones that turn a one-off bad run into a
         * boot loop, so they are also force-reset here on every launch:
         *   1. BootReceiver is forcibly disabled. Its enabled state is stored
         *      by the system package manager and survives app updates, so a
         *      leftover "on" from an older build would still autostart.
         *   2. soft_reboot / disable_modules are cleared in the prefs file
         *      that bootstrap.c reads.
         */
        getPackageManager().setComponentEnabledSetting(
                new ComponentName(this, BootReceiver.class),
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP);
        mDeCtx.getSharedPreferences(ExploitRunner.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean("soft_reboot", false)
                .putBoolean("disable_modules", false)
                .apply();

        getActionBar().setSubtitle("unified");

        btnRun = findViewById(R.id.btnRun);
        outputScroll = findViewById(R.id.outputScroll);
        outputView = findViewById(R.id.outputView);
        spinnerMethod = findViewById(R.id.spinnerMethod);
        spinnerFlavor = findViewById(R.id.spinnerFlavor);

        List<String> methodEntries = new ArrayList<>();
        for (String s : METHOD_LABELS) methodEntries.add(s);
        ArrayAdapter<String> methodAdapter = new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item, methodEntries) {
            @Override
            public boolean isEnabled(int pos) { return pos != 0; }
        };
        methodAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerMethod.setAdapter(methodAdapter);
        spinnerMethod.setSelection(0);
        spinnerMethod.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (pos == 0) { mValidMethodPos = 0; updateRunButton(); return; }
                mValidMethodPos = pos;
                SharedPreferences prefs = mDeCtx.getSharedPreferences(
                        ExploitRunner.PREFS_NAME, Context.MODE_PRIVATE);
                prefs.edit().putString(ExploitRunner.PREF_METHOD, METHOD_IDS[pos]).apply();
                updateRunButton();
            }
            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });

        List<String> entries = new ArrayList<>();
        for (String s : FLAVOR_LABELS) entries.add(s);
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item, entries) {
            @Override
            public boolean isEnabled(int pos) { return pos != 0; }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerFlavor.setAdapter(adapter);

        /* Always start at "Select a root flavor" - user must pick every time. */
        spinnerFlavor.setSelection(0);

        spinnerFlavor.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (pos == 0) {
                    mValidFlavorPos = 0;
                    updateRunButton();
                    return;
                }
                mValidFlavorPos = pos;
                SharedPreferences prefs = mDeCtx.getSharedPreferences(
                        ExploitRunner.PREFS_NAME, Context.MODE_PRIVATE);
                prefs.edit()
                     .putString(ExploitRunner.PREF_FLAVOR, FLAVOR_IDS[pos])
                     .putString(ExploitRunner.PREF_SU_MANAGER, FLAVOR_MGRS[pos])
                     .apply();
                updateRunButton();
            }
            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });

        updateRunButton();

        btnRun.setOnClickListener(v -> {
            btnRun.setEnabled(false);
            outputView.setText("");
            mExec.execute(this::runExploit);
        });
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        /* v16: settings entry removed - the action bar menu stays empty. */
        return false;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        return super.onOptionsItemSelected(item);
    }

    private void updateRunButton() {
        btnRun.setEnabled(mValidMethodPos >= 1 && mValidFlavorPos >= 1 && !new File("/dev/df").exists());
    }

    private void runExploit() {
        try {
            int rc = ExploitRunner.run(mDeCtx, this);
            String msg = rc == 0 ? "DFRoot: SUCCESS"
                       : rc == 1 ? "DFRoot: Error - ksud nonzero exit"
                       : rc == 2 ? "DFRoot: Error - check output above"
                       : "DFRoot: Error - failed to patch files";
            mMain.post(() -> Toast.makeText(this, msg, Toast.LENGTH_LONG).show());
        } catch (Exception e) {
            Log.e(TAG, "exploit exception", e);
            report("\nexception: " + e + "\n");
        } finally {
            mMain.post(this::updateRunButton);
        }
    }
}
