package org.oops.vivonet;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.util.Log;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;

public final class MainActivity extends Activity {

    private static final String TAG = "VivoNetMode";
    private static final long POLL_INTERVAL_MS = 2000L;
    private static final String STATE_SLOT = "slot";
    private static final String STATE_TOUCHED = "touched";
    private static final String STATE_SELECTION = "selection";

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private TextView supportedView;
    private TextView currentView;
    private LinearLayout familiesContainer;
    private LinearLayout bottomBar;
    private final List<TextView> tabViews = new ArrayList<>();

    private final List<FamilyRow> rows = new ArrayList<>();
    private final List<Integer> activeSlots = new ArrayList<>();
    private final Map<Integer, SlotState> slotsByIndex = new LinkedHashMap<>();
    private final Map<Integer, Long> supportedBySlot = new LinkedHashMap<>();
    private final Map<Integer, Long> universeBySlot = new LinkedHashMap<>();
    private long supportedUnion;
    private int selectedSlotIndex;

    private volatile INetworkModeService networkModeService;
    private volatile Shizuku.UserServiceArgs userServiceArgs;
    private int refreshGeneration;
    private boolean updatingChecks;
    private boolean permissionScreenShown;
    private boolean userTouched;
    private boolean refreshInFlight;
    private String familySignature = "";
    private boolean advancedMode;
    private Button applyButton;
    private boolean applyInFlight;
    private boolean destroyed;
    private long restoreSelection = -1L;

    /** Re-reads the live telephony state while the screen is in front. */
    private final Runnable pollTask = new Runnable() {
        @Override
        public void run() {
            refreshState();
            mainHandler.postDelayed(this, POLL_INTERVAL_MS);
        }
    };

    private final ServiceConnection userServiceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            networkModeService = INetworkModeService.Stub.asInterface(binder);
            mainHandler.post(() -> {
                if (destroyed) return;
                log("Privileged user service connected.");
                refreshState();
            });
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            networkModeService = null;
            userServiceArgs = null;
            mainHandler.post(() -> {
                if (destroyed) return;
                log("Privileged user service disconnected.");
                if (isFinishing() || isDestroyed() || executor.isShutdown()) return;
                bindUserServiceIfReady();
                refreshState();
            });
        }
    };

    private final Shizuku.OnBinderReceivedListener binderReceivedListener = () -> mainHandler.post(() -> {
        if (destroyed) return;
        bindUserServiceIfReady();
        refreshState();
    });

    private final Shizuku.OnBinderDeadListener binderDeadListener = () -> mainHandler.post(() -> {
        networkModeService = null;
        userServiceArgs = null;
    });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!hasShizukuAccess()) {
            openPermissionScreen();
            return;
        }
        RatRegistry.configure(TelephonyAtoms.collect());
        setContentView(R.layout.activity_main);

        supportedView = findViewById(R.id.supported);
        currentView = findViewById(R.id.current);
        familiesContainer = findViewById(R.id.families);
        bottomBar = findViewById(R.id.bottom_bar);

        applyButton = findViewById(R.id.apply);
        applyButton.setOnClickListener(v -> applySelection());

        if (savedInstanceState != null) {
            selectedSlotIndex = savedInstanceState.getInt(STATE_SLOT, 0);
            if (savedInstanceState.getBoolean(STATE_TOUCHED, false)) {
                restoreSelection = savedInstanceState.getLong(STATE_SELECTION, -1L);
                userTouched = true;
            }
        }

        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener);
        Shizuku.addBinderDeadListener(binderDeadListener);

        refreshState();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.main, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == R.id.action_settings) {
            startActivity(new Intent(this, SettingsActivity.class));
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!hasShizukuAccess()) {
            openPermissionScreen();
            return;
        }
        refreshState();
        mainHandler.removeCallbacks(pollTask);
        mainHandler.postDelayed(pollTask, POLL_INTERVAL_MS);
    }

    @Override
    protected void onPause() {
        mainHandler.removeCallbacks(pollTask);
        super.onPause();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_SLOT, selectedSlotIndex);
        outState.putBoolean(STATE_TOUCHED, userTouched);
        outState.putLong(STATE_SELECTION, userTouched ? collectSelection() : -1L);
    }

    private long collectSelection() {
        long selected = 0L;
        for (FamilyRow row : rows) {
            for (AtomRow atomRow : row.atoms) {
                if (atomRow.view.isChecked()) selected |= atomRow.atom.bit;
            }
        }
        return selected;
    }

    private boolean hasShizukuAccess() {
        try {
            return Shizuku.pingBinder()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private void openPermissionScreen() {
        if (permissionScreenShown) return;
        permissionScreenShown = true;
        startActivity(new Intent(this, PermissionActivity.class));
        finish();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        mainHandler.removeCallbacks(pollTask);
        executor.shutdownNow();
        Shizuku.removeBinderReceivedListener(binderReceivedListener);
        Shizuku.removeBinderDeadListener(binderDeadListener);
        Shizuku.UserServiceArgs args = userServiceArgs;
        if (args != null) {
            try {
                Shizuku.unbindUserService(args, userServiceConnection, true);
            } catch (Throwable ignored) {
                // Shizuku is already gone.
            }
        }
        super.onDestroy();
    }

    private boolean ensureShizukuReady() {
        if (!hasShizukuAccess()) {
            openPermissionScreen();
            return false;
        }
        return true;
    }

    private void bindUserServiceIfReady() {
        if (destroyed || executor.isShutdown()) return;
        if (networkModeService != null || userServiceArgs != null) return;
        if (!Shizuku.pingBinder()
                || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
                new ComponentName(getPackageName(), NetworkModeService.class.getName()))
                .daemon(false)
                .processNameSuffix("netmode")
                .debuggable(false)
                .version(3);
        try {
            Shizuku.bindUserService(args, userServiceConnection);
            userServiceArgs = args;
            log("Binding privileged user service...");
        } catch (Throwable t) {
            userServiceArgs = null;
            log("User service bind failed: " + t);
        }
    }

    private void refreshState() {
        if (destroyed || executor.isShutdown()) return;
        if (refreshInFlight) return;
        refreshInFlight = true;
        bindUserServiceIfReady();
        final int generation = ++refreshGeneration;
        executor.execute(() -> {
          try {
            INetworkModeService service = networkModeService;
            List<Integer> slots = new ArrayList<>();
            if (service != null) {
                try {
                    int[] reported = service.getActiveSlots();
                    if (reported != null) {
                        for (int slot : reported) {
                            if (slot >= 0) slots.add(slot);
                        }
                    }
                } catch (RemoteException e) {
                    networkModeService = null;
                    service = null;
                }
            }
            Map<Integer, Long> supported = new LinkedHashMap<>();
            Map<Integer, SlotState> states = new LinkedHashMap<>();
            long supportedUnion = 0L;
            for (int slot : slots) {
                long mask = readSupported(service, slot);
                supported.put(slot, mask);
                if (mask > 0) supportedUnion |= mask;
            }
            for (int slot : slots) {
                states.put(slot, readAllowed(service, slot));
            }

            Map<Integer, Long> universe = new LinkedHashMap<>();
            for (int slot : slots) {
                long capability = supported.get(slot) > 0 ? supported.get(slot) : supportedUnion;
                long value = capability > 0
                        ? RatRegistry.expand(capability)
                        : RatRegistry.knownMask();
                long allowed = states.get(slot).mask;
                if (allowed > 0) value |= allowed;
                universe.put(slot, value);
            }

            final long union = supportedUnion;
            mainHandler.post(() -> {
                refreshInFlight = false;
                if (destroyed || generation != refreshGeneration) return;
                activeSlots.clear();
                activeSlots.addAll(slots);
                slotsByIndex.clear();
                slotsByIndex.putAll(states);
                universeBySlot.clear();
                universeBySlot.putAll(universe);
                supportedBySlot.clear();
                supportedBySlot.putAll(supported);
                this.supportedUnion = union;
                if (selectedSlotIndex >= activeSlots.size()) selectedSlotIndex = 0;
                if (bottomBar.getChildCount() != activeSlots.size()) {
                    renderTabs();
                } else {
                    updateTabSelection();
                }
                renderSupported();
                renderFamilies();
                renderSlots();
                for (SlotState state : states.values()) {
                    log("SIM " + (state.slot + 1) + ": " + describeSlot(state));
                }
            });
          } catch (Throwable t) {
            Log.e(TAG, "refresh failed", t);
            mainHandler.post(() -> refreshInFlight = false);
          }
        });
    }

    private long readSupported(INetworkModeService service, int slot) {
        if (service == null) return -1L;
        try {
            long mask = service.getSupportedMask(slot);
            return mask > 0 ? mask : -1L;
        } catch (RemoteException e) {
            networkModeService = null;
            return -1L;
        }
    }

    private SlotState readAllowed(INetworkModeService service, int slot) {
        if (service != null) {
            try {
                long mask = service.getAllowedMask(slot);
                if (mask >= 0) return new SlotState(slot, mask, null);
            } catch (RemoteException e) {
                networkModeService = null;
            }
        }
        ShizukuShell.Result result = ShizukuShell.run(new String[]{"cmd", "phone",
                "get-allowed-network-types-for-users", "-s", Integer.toString(slot)});
        if (result.exitCode != 0) {
            return new SlotState(slot, -1L, firstLine(result.stderr));
        }
        long mask = RatRegistry.parse(result.stdout);
        if (mask <= 0) {
            return new SlotState(slot, -1L,
                    "unexpected getter output: " + result.stdout.trim());
        }
        return new SlotState(slot, mask, null);
    }

    private int selectedSlot() {
        if (activeSlots.isEmpty()) return 0;
        if (selectedSlotIndex < 0 || selectedSlotIndex >= activeSlots.size()) {
            selectedSlotIndex = 0;
        }
        return activeSlots.get(selectedSlotIndex);
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }

    private void renderTabs() {
        bottomBar.removeAllViews();
        tabViews.clear();
        int padding = dp(12);
        android.util.TypedValue ripple = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
        for (int i = 0; i < activeSlots.size(); i++) {
            final int index = i;
            TextView tab = new TextView(this);
            tab.setLayoutParams(new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            tab.setGravity(Gravity.CENTER);
            tab.setPadding(padding, padding, padding, padding);
            tab.setMinHeight(dp(48));
            tab.setTextSize(16);
            tab.setText(getString(R.string.sim_tab, activeSlots.get(i) + 1));
            tab.setFocusable(true);
            tab.setClickable(true);
            tab.setBackgroundResource(ripple.resourceId);
            tab.setOnClickListener(v -> selectSlot(index));
            bottomBar.addView(tab);
            tabViews.add(tab);
        }
        updateTabSelection();
    }

    private void updateTabSelection() {
        for (int i = 0; i < tabViews.size(); i++) {
            TextView tab = tabViews.get(i);
            boolean selected = i == selectedSlotIndex;
            tab.setSelected(selected);
            tab.setTextColor(selected ? 0xFF303F9F : 0xFF212121);
            tab.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
            int number = activeSlots.get(i) + 1;
            tab.setContentDescription(selected
                    ? getString(R.string.sim_tab_selected, number)
                    : getString(R.string.sim_tab, number));
        }
    }

    private void selectSlot(int index) {
        if (index == selectedSlotIndex) return;
        selectedSlotIndex = index;
        userTouched = false;
        familySignature = "";
        updateTabSelection();
        renderSupported();
        renderFamilies();
        renderSlots();
    }

    private void renderSupported() {
        long mask = supportedBySlot.getOrDefault(selectedSlot(), 0L);
        if (mask <= 0L) mask = supportedUnion;
        if (mask <= 0L) {
            supportedView.setText(R.string.supported_unknown);
            return;
        }
        supportedView.setText(getString(R.string.capability,
                RatRegistry.describe(mask),
                Long.toHexString(mask)));
    }

    private void renderFamilies() {
        boolean advanced = Prefs.advancedMode(this);
        if (advanced != advancedMode) {
            advancedMode = advanced;
            familySignature = "";
        }
        int slot = selectedSlot();
        long slotUniverse = universeBySlot.getOrDefault(slot, 0L);
        Map<String, List<RatRegistry.Atom>> atomsByFamily = new LinkedHashMap<>();
        for (RatRegistry.Atom atom : RatRegistry.selectableAtoms()) {
            if (atom.familyId == null) continue;
            if ((slotUniverse & atom.bit) == 0L) continue;
            List<RatRegistry.Atom> atoms = atomsByFamily.get(atom.familyId);
            if (atoms == null) {
                atoms = new ArrayList<>();
                atomsByFamily.put(atom.familyId, atoms);
            }
            atoms.add(atom);
        }

        List<RatRegistry.Family> visible = new ArrayList<>();
        StringBuilder signature = new StringBuilder("slot:").append(slot)
                .append(";adv:").append(advancedMode).append(';');
        for (RatRegistry.Family family : RatRegistry.families()) {
            List<RatRegistry.Atom> atoms = atomsByFamily.get(family.id);
            if (atoms == null || atoms.isEmpty()) continue;
            visible.add(family);
            signature.append(family.id).append(':');
            for (RatRegistry.Atom atom : atoms) {
                signature.append(Long.toHexString(atom.bit)).append(',');
            }
            signature.append(';');
        }
        if (!signature.toString().equals(familySignature)) {
            familySignature = signature.toString();
            rebuildFamilyRows(visible, atomsByFamily);
            boolean restored = false;
            if (restoreSelection >= 0L) {
                long saved = restoreSelection;
                restoreSelection = -1L;
                updatingChecks = true;
                for (FamilyRow row : rows) {
                    for (AtomRow atomRow : row.atoms) {
                        atomRow.view.setChecked(atomRow.view.isEnabled()
                                && (saved & atomRow.atom.bit) != 0L);
                    }
                }
                updatingChecks = false;
                for (FamilyRow row : rows) syncFamilyState(row);
                restored = true;
            }
            if (!restored) userTouched = false;
        }

        long universe = universeBySlot.getOrDefault(slot, 0L);
        SlotState state = slotsByIndex.get(slot);
        boolean readable = state != null && state.mask >= 0;
        for (FamilyRow row : rows) {
            boolean familyEnabled = false;
            for (AtomRow atomRow : row.atoms) {
                boolean enabled = (universe & atomRow.atom.bit) != 0L;
                atomRow.view.setEnabled(enabled);
                if (!userTouched) {
                    updatingChecks = true;
                    atomRow.view.setChecked(enabled && readable
                            && (state.mask & atomRow.atom.bit) != 0L);
                    updatingChecks = false;
                }
                familyEnabled |= enabled;
            }
            row.view.setEnabled(familyEnabled);
            syncFamilyState(row);
        }
    }

    private void rebuildFamilyRows(List<RatRegistry.Family> visible,
                                   Map<String, List<RatRegistry.Atom>> atomsByFamily) {
        familiesContainer.removeAllViews();
        rows.clear();
        int indent = (int) (24 * getResources().getDisplayMetrics().density);
        for (RatRegistry.Family family : visible) {
            LinearLayout block = new LinearLayout(this);
            block.setOrientation(LinearLayout.VERTICAL);

            TriStateCheckBox familyBox = new TriStateCheckBox(this);
            familyBox.setButtonDrawable(R.drawable.checkbox_tri);
            familyBox.setText(family.label);
            familyBox.setMinHeight(dp(48));
            block.addView(familyBox);

            LinearLayout atomsContainer = new LinearLayout(this);
            atomsContainer.setOrientation(LinearLayout.VERTICAL);
            atomsContainer.setPadding(indent, 0, 0, 0);
            if (advancedMode) block.addView(atomsContainer);
            familiesContainer.addView(block);

            FamilyRow row = new FamilyRow(family, familyBox);
            for (RatRegistry.Atom atom : atomsByFamily.get(family.id)) {
                CheckBox atomBox = new CheckBox(this);
                atomBox.setButtonDrawable(R.drawable.checkbox_tri);
                atomBox.setText(atom.name);
                atomBox.setMinHeight(dp(48));
                atomsContainer.addView(atomBox);
                row.atoms.add(new AtomRow(atom, atomBox));
            }

            familyBox.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (updatingChecks) return;
                userTouched = true;
                updatingChecks = true;
                for (AtomRow atomRow : row.atoms) {
                    if (atomRow.view.isEnabled()) atomRow.view.setChecked(isChecked);
                }
                updatingChecks = false;
                syncFamilyState(row);
            });
            for (AtomRow atomRow : row.atoms) {
                atomRow.view.setOnCheckedChangeListener((buttonView, isChecked) -> {
                    if (updatingChecks) return;
                    userTouched = true;
                    syncFamilyState(row);
                });
            }
            rows.add(row);
        }
    }

    private void syncFamilyState(FamilyRow row) {
        int enabled = 0;
        int checked = 0;
        for (AtomRow atomRow : row.atoms) {
            if (!atomRow.view.isEnabled()) continue;
            enabled++;
            if (atomRow.view.isChecked()) checked++;
        }
        boolean partial = checked > 0 && checked < enabled;
        updatingChecks = true;
        row.view.setChecked(enabled > 0 && checked == enabled);
        row.view.setPartial(partial);
        row.view.setText(row.family.label);
        updatingChecks = false;
    }

    private void renderSlots() {
        if (activeSlots.isEmpty()) {
            currentView.setText(R.string.no_slots);
            return;
        }
        StringBuilder text = new StringBuilder(getString(R.string.current_slots));
        SlotState state = slotsByIndex.get(selectedSlot());
        if (state != null) text.append('\n').append(describeSlot(state));
        currentView.setText(text);
    }

    private void applySelection() {
        if (applyInFlight || destroyed || executor.isShutdown()) return;
        final long selectedAtoms = collectSelection();
        if (selectedAtoms == 0L) {
            toast(getString(R.string.select_one));
            return;
        }
        if (!ensureShizukuReady()) return;
        final INetworkModeService service = networkModeService;
        if (service == null) {
            toast(getString(R.string.service_unavailable));
            return;
        }
        final int slot = selectedSlot();
        SlotState state = slotsByIndex.get(slot);
        if (state == null || state.mask < 0L) {
            toast(getString(R.string.state_unavailable, slot + 1));
            return;
        }
        final long universe = universeBySlot.getOrDefault(slot, 0L);
        applyInFlight = true;
        applyButton.setEnabled(false);
        executor.execute(() -> {
            String message;
            try {
                // Re-read right before composing: the poll cache can be stale.
                long current = service.getAllowedMask(slot);
                if (current < 0L) {
                    message = getString(R.string.state_unavailable, slot + 1);
                } else {
                    long desired = RatRegistry.composeAtoms(selectedAtoms, universe, current,
                            RatRegistry.knownMask());
                    if (desired == 0L) {
                        message = getString(R.string.not_supported, slot + 1);
                    } else if (!service.setAllowedMask(slot, desired)) {
                        message = getString(R.string.apply_failed, slot + 1);
                    } else {
                        long actual = service.getAllowedMask(slot);
                        if (actual == desired) {
                            message = getString(R.string.apply_ok, slot + 1, describeMask(actual));
                        } else if (actual >= 0L) {
                            message = getString(R.string.apply_kept, slot + 1,
                                    describeMask(actual), describeMask(desired));
                        } else {
                            message = getString(R.string.apply_unknown, slot + 1);
                        }
                    }
                }
            } catch (RemoteException e) {
                networkModeService = null;
                message = getString(R.string.apply_failed, slot + 1);
            }
            final String result = message;
            mainHandler.post(() -> {
                if (destroyed) return;
                applyInFlight = false;
                applyButton.setEnabled(true);
                log(result);
                toast(result);
                userTouched = false;
                refreshState();
            });
        });
    }

    private static String describeMask(long mask) {
        return RatRegistry.describe(mask) + " (0x" + Long.toHexString(mask) + ")";
    }

    private static String describeSlot(SlotState state) {
        if (state.mask >= 0) return describeMask(state.mask);
        return "unavailable (" + state.error + ")";
    }

    private static String firstLine(String text) {
        if (text == null) return "unknown error";
        String trimmed = text.trim();
        int newline = trimmed.indexOf('\n');
        return newline < 0 ? trimmed : trimmed.substring(0, newline);
    }

    private void log(String message) {
        Log.d(TAG, message);
    }

    private void toast(CharSequence message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private static final class FamilyRow {
        final RatRegistry.Family family;
        final TriStateCheckBox view;
        final List<AtomRow> atoms = new ArrayList<>();

        FamilyRow(RatRegistry.Family family, TriStateCheckBox view) {
            this.family = family;
            this.view = view;
        }
    }

    private static final class AtomRow {
        final RatRegistry.Atom atom;
        final CheckBox view;

        AtomRow(RatRegistry.Atom atom, CheckBox view) {
            this.atom = atom;
            this.view = view;
        }
    }

    private static final class SlotState {
        final int slot;
        final long mask;
        final String error;

        SlotState(int slot, long mask, String error) {
            this.slot = slot;
            this.mask = mask;
            this.error = error;
        }
    }

}
