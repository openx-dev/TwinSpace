package im.openx.twinspace;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * TwinSpace (双影空间) — Flagship Consumer UI & Zero-Friction Multi-Space Experience.
 * Bottom-navigated 4-tab layout + Tactile Ripple Cards + Smooth Rounded Bottom Sheets.
 */
public final class MainActivity extends Activity {
    private static final int TAB_MY_CLONES = 0;
    private static final int TAB_ADD_CLONE = 1;
    private static final int TAB_SPACES = 2;
    private static final int TAB_ADVISOR = 3;
    private static final int REQ_PROVISION_MANAGED = 9101;
    private static final int REQ_STANDALONE_OP = 9102;
    private static final int REQ_PERM_GET_APPS = 9103;
    private static final String PERM_GET_INSTALLED_APPS = "com.android.permission.GET_INSTALLED_APPS";

    private final ExecutorService bgPool = Executors.newCachedThreadPool();

    private int currentTab = TAB_MY_CLONES;
    private String spaceFilter = "all";       // "all" | "clone" | "managed" | "private"
    private String selectedCategory = "全部";
    private String searchQuery = "";
    private boolean vaultUnlockedInSession = false;
    private String cachedAiAdvice = "";
    private boolean aiLoading = false;
    private TwinEngineClient.AppEntry pendingStandaloneCloneApp = null;

    private TwinEngineClient.EngineSnapshot snapshot;

    private LinearLayout topHeaderLayout;
    private TextView statusPillView;
    private ScrollView contentScroll;
    private LinearLayout contentContainer;
    private LinearLayout bottomNavLayout;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (StandaloneProfileEngine.isRunningInManagedProfile(this)) {
            StandaloneProfileEngine.initializeManagedProfileOwner(this);
        }
        Window w = getWindow();
        if (w != null) {
            w.setStatusBarColor(UiKit.BG_CANVAS);
            w.setNavigationBarColor(UiKit.BG_NAV);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiKit.BG_CANVAS);

        // 1. Sleek Top Brand Header
        topHeaderLayout = new LinearLayout(this);
        topHeaderLayout.setOrientation(LinearLayout.HORIZONTAL);
        topHeaderLayout.setGravity(Gravity.CENTER_VERTICAL);
        topHeaderLayout.setPadding(dp(18), dp(48), dp(18), dp(12));

        ImageView brandLogo = new ImageView(this);
        brandLogo.setImageResource(R.drawable.ic_brand_logo);
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(dp(40), dp(40));
        logoLp.rightMargin = dp(11);
        brandLogo.setLayoutParams(logoLp);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView appTitle = new TextView(this);
        appTitle.setText("双影空间");
        appTitle.setTextColor(UiKit.TEXT_PRIMARY);
        appTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        appTitle.setTypeface(Typeface.DEFAULT_BOLD);
        titleCol.addView(appTitle);

        TextView appSub = new TextView(this);
        appSub.setText("多账号独立并行 · 原生安全零封号");
        appSub.setTextColor(UiKit.TEXT_SECONDARY);
        appSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        titleCol.addView(appSub);

        statusPillView = new TextView(this);
        statusPillView.setText("● 检测中");
        statusPillView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        statusPillView.setTypeface(Typeface.DEFAULT_BOLD);
        statusPillView.setTextColor(UiKit.TEXT_SECONDARY);
        statusPillView.setPadding(dp(11), dp(6), dp(11), dp(6));
        statusPillView.setBackground(UiKit.rippleSurface(UiKit.BG_CARD, UiKit.STROKE_CARD, dp(1), dp(16)));
        statusPillView.setOnClickListener(v -> {
            if (snapshot != null && !snapshot.helperOnline && !snapshot.standaloneProfileReady) {
                if (snapshot.hasUnreadyProfile) {
                    promptRepairStuckProfile();
                } else {
                    promptActivateStandaloneEngine(null);
                }
            } else {
                refreshAll(true);
            }
        });

        topHeaderLayout.addView(brandLogo);
        topHeaderLayout.addView(titleCol);
        topHeaderLayout.addView(statusPillView);
        root.addView(topHeaderLayout);

        // 2. Main Scrollable Viewport (Clean, hidden scrollbar)
        contentScroll = new ScrollView(this);
        contentScroll.setFillViewport(true);
        contentScroll.setVerticalScrollBarEnabled(false);
        contentScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        contentScroll.setLayoutParams(scrollLp);

        contentContainer = new LinearLayout(this);
        contentContainer.setOrientation(LinearLayout.VERTICAL);
        contentContainer.setPadding(dp(16), dp(4), dp(16), dp(24));
        contentScroll.addView(contentContainer);
        root.addView(contentScroll);

        // 3. Top Hairline Divider + Modern Bottom Navigation Bar
        View navDivider = new View(this);
        navDivider.setBackgroundColor(UiKit.STROKE_SUBTLE);
        root.addView(navDivider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.8f))));

        bottomNavLayout = new LinearLayout(this);
        bottomNavLayout.setOrientation(LinearLayout.HORIZONTAL);
        bottomNavLayout.setBackgroundColor(UiKit.BG_NAV);
        bottomNavLayout.setGravity(Gravity.CENTER_VERTICAL);
        bottomNavLayout.setPadding(dp(8), dp(8), dp(8), dp(16));
        root.addView(bottomNavLayout, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Edge-to-Edge WindowInsets handling for Android 设备 punch-hole & gesture bar
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets sys = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            topHeaderLayout.setPadding(
                    dp(18) + sys.left,
                    Math.max(dp(44), sys.top + dp(10)),
                    dp(18) + sys.right,
                    dp(12)
            );
            bottomNavLayout.setPadding(
                    dp(8) + sys.left,
                    dp(7),
                    dp(8) + sys.right,
                    Math.max(dp(12), sys.bottom + dp(4))
            );
            return insets;
        });

        setContentView(root);
        renderBottomNav();
        ensureGetInstalledAppsPermission();
        refreshAll(false);
    }

    private void ensureGetInstalledAppsPermission() {
        try {
            getPackageManager().getPermissionInfo(PERM_GET_INSTALLED_APPS, 0);
            if (checkSelfPermission(PERM_GET_INSTALLED_APPS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{PERM_GET_INSTALLED_APPS}, REQ_PERM_GET_APPS);
            }
        } catch (Throwable ignored) {
            // Standard AOSP device without OEM GET_INSTALLED_APPS permission
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERM_GET_APPS) {
            refreshAll(false);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshAll(false);
    }

    private void switchTab(int tab) {
        currentTab = tab;
        renderBottomNav();
        renderContent();
        contentScroll.scrollTo(0, 0);
    }

    private void renderBottomNav() {
        bottomNavLayout.removeAllViews();
        String[] titles = new String[]{"我的分身", "添加分身", "空间管理", "智能顾问"};
        int[] icons = new int[]{
                UiKit.ICON_TAB_CLONES,
                UiKit.ICON_TAB_ADD,
                UiKit.ICON_TAB_SPACES,
                UiKit.ICON_TAB_AI
        };

        for (int i = 0; i < titles.length; i++) {
            final int idx = i;
            boolean active = (currentTab == i);

            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setPadding(dp(4), dp(4), dp(4), dp(4));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            item.setLayoutParams(lp);
            item.setBackground(UiKit.rippleSurface(Color.TRANSPARENT, 0, 0, dp(14)));

            // Active pill capsule behind icon
            FrameLayout iconPill = new FrameLayout(this);
            LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(dp(52), dp(30));
            iconPill.setLayoutParams(pillLp);
            if (active) {
                iconPill.setBackground(UiKit.shape(0x283B82F6, 0x553B82F6, dp(1), dp(15)));
            }

            ImageView iv = new ImageView(this);
            int iconColor = active ? 0xFF60A5FA : UiKit.TEXT_MUTED;
            iv.setImageDrawable(UiKit.navIcon(this, icons[i], iconColor, 21));
            FrameLayout.LayoutParams ivLp = new FrameLayout.LayoutParams(dp(21), dp(21), Gravity.CENTER);
            iconPill.addView(iv, ivLp);

            // Badge count dot on "我的分身"
            if (i == TAB_MY_CLONES && snapshot != null && !snapshot.clonedInstances.isEmpty()) {
                TextView badge = new TextView(this);
                badge.setText(String.valueOf(snapshot.clonedInstances.size()));
                badge.setTextColor(Color.WHITE);
                badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
                badge.setTypeface(Typeface.DEFAULT_BOLD);
                badge.setGravity(Gravity.CENTER);
                badge.setPadding(dp(4.5f), 0, dp(4.5f), 0);
                badge.setBackground(UiKit.shape(UiKit.ACCENT_CLONE, UiKit.BG_NAV, dp(1.5f), dp(8)));
                FrameLayout.LayoutParams bLp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, dp(15), Gravity.TOP | Gravity.END);
                bLp.rightMargin = dp(4);
                iconPill.addView(badge, bLp);
            }

            TextView tv = new TextView(this);
            tv.setText(titles[i]);
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            tv.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            tv.setTextColor(active ? UiKit.TEXT_PRIMARY : UiKit.TEXT_MUTED);
            tv.setPadding(0, dp(3.5f), 0, 0);
            tv.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            item.addView(iconPill);
            item.addView(tv);
            item.setOnClickListener(v -> switchTab(idx));
            bottomNavLayout.addView(item);
        }
    }

    private void refreshAll(final boolean showToast) {
        bgPool.submit(() -> {
            final TwinEngineClient.EngineSnapshot snap = TwinEngineClient.loadSnapshot(getApplicationContext(), false);
            runOnUiThread(() -> {
                snapshot = snap;
                if (snap.helperOnline) {
                    statusPillView.setText("● 四开引擎就绪");
                    statusPillView.setTextColor(0xFF34D399);
                    statusPillView.setBackground(UiKit.rippleSurface(0xFF0A2E24, 0xFF10B981, dp(1), dp(16)));
                } else if (snap.standaloneProfileReady) {
                    statusPillView.setText("● 独立引擎就绪");
                    statusPillView.setTextColor(0xFF34D399);
                    statusPillView.setBackground(UiKit.rippleSurface(0xFF0A2E24, 0xFF10B981, dp(1), dp(16)));
                } else if (snap.hasUnreadyProfile) {
                    statusPillView.setText("● 需修复空间");
                    statusPillView.setTextColor(0xFFFCA5A5);
                    statusPillView.setBackground(UiKit.rippleSurface(0xFF3B1219, 0xFFEF4444, dp(1), dp(16)));
                } else {
                    statusPillView.setText("● 激活独立引擎");
                    statusPillView.setTextColor(0xFFFBBF24);
                    statusPillView.setBackground(UiKit.rippleSurface(0xFF2E1F0A, 0xFFF59E0B, dp(1), dp(16)));
                }
                renderBottomNav();
                renderContent();
                if (snap.standaloneProfileReady && pendingStandaloneCloneApp != null) {
                    TwinEngineClient.AppEntry queued = pendingStandaloneCloneApp;
                    pendingStandaloneCloneApp = null;
                    StandaloneProfileEngine.dispatchCloneApp(MainActivity.this, queued.packageName, queued.label, REQ_STANDALONE_OP);
                }
                if (showToast) {
                    Toast.makeText(MainActivity.this, "分身状态已同步更新", Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private void renderContent() {
        contentContainer.removeAllViews();
        if (snapshot == null) {
            LinearLayout loadingBox = makeCard(UiKit.BG_CARD, UiKit.STROKE_SUBTLE);
            loadingBox.setGravity(Gravity.CENTER);
            loadingBox.setPadding(dp(20), dp(36), dp(20), dp(36));
            TextView tv = new TextView(this);
            tv.setText("正在加载分身空间...");
            tv.setTextColor(UiKit.TEXT_SECONDARY);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            loadingBox.addView(tv);
            contentContainer.addView(loadingBox);
            return;
        }

        if (snapshot.runningInsideManagedProfile) {
            LinearLayout insideCard = makeCard(0xFF0B2520, 0xFF10B981);
            TextView it = new TextView(this);
            it.setText("✓ 当前处于独立分身空间（Profile Owner 已激活）");
            it.setTextColor(0xFF34D399);
            it.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            it.setTypeface(Typeface.DEFAULT_BOLD);
            insideCard.addView(it);
            TextView idesc = new TextView(this);
            idesc.setText("双影独立分身引擎已完成初始化。请返回主空间桌面的「双影空间」管理与一键多开应用。");
            idesc.setTextColor(UiKit.TEXT_SECONDARY);
            idesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            idesc.setPadding(0, dp(4), 0, 0);
            insideCard.addView(idesc);
            contentContainer.addView(insideCard);
        } else if (snapshot.hasUnreadyProfile) {
            LinearLayout repairCard = makeCard(0xFF2A1215, 0xFFEF4444);
            TextView rt = new TextView(this);
            rt.setText("⚠️ 检测到残留/未激活的工作资料空间");
            rt.setTextColor(0xFFFCA5A5);
            rt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
            rt.setTypeface(Typeface.DEFAULT_BOLD);
            repairCard.addView(rt);
            TextView rdesc = new TextView(this);
            rdesc.setText("系统存在未完成初始化的工作资料，导致无法直接创建新分身。点击下方按钮一键修复或前往系统设置移除残留工作资料后重新激活。");
            rdesc.setTextColor(UiKit.TEXT_SECONDARY);
            rdesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            rdesc.setLineSpacing(dp(2), 1.05f);
            rdesc.setPadding(0, dp(5), 0, dp(10));
            repairCard.addView(rdesc);
            TextView rBtn = makePrimaryButton("一键修复 / 清理残留空间", 0xFFDC2626, 0xFFEA580C);
            rBtn.setOnClickListener(v -> promptRepairStuckProfile());
            repairCard.addView(rBtn);
            contentContainer.addView(repairCard);
        }

        if (currentTab == TAB_MY_CLONES) {
            renderMyClonesTab();
        } else if (currentTab == TAB_ADD_CLONE) {
            renderAddCloneTab();
        } else if (currentTab == TAB_SPACES) {
            renderSpacesTab();
        } else {
            renderAdvisorTab();
        }
    }

    // =========================================================================
    // TAB 0: 我的分身 (Default Home — Clean Cards + 1-Tap Open + Bottom Sheet)
    // =========================================================================
    private void renderMyClonesTab() {
        SharedPreferences sp = getSharedPreferences(ProxyLaunchActivity.PREFS_SECURITY, Context.MODE_PRIVATE);
        final String vaultPin = sp.getString(ProxyLaunchActivity.KEY_VAULT_PIN, "");
        final boolean vaultLocked = !vaultPin.isEmpty() && !vaultUnlockedInSession;

        // 1. Space Quick Filter Capsules Row (4 equal columns, zero clipping!)
        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams fRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fRowLp.bottomMargin = dp(12);
        filterRow.setLayoutParams(fRowLp);

        int companionCloneExtra = 0;
        for (TwinEngineClient.ClonedInstance ci : snapshot.clonedInstances) {
            if (ci.isOfficialCompanion && "clone".equals(ci.spaceKey)) {
                companionCloneExtra++;
            }
        }
        int cAll = snapshot.clonedInstances.size() - (vaultLocked ? snapshot.privateSpace.packages.size() : 0);
        if (cAll < 0) cAll = 0;
        int cClone = snapshot.cloneSpace.packages.size() + companionCloneExtra;
        int cWork = snapshot.managedSpace.packages.size();
        int cPriv = snapshot.privateSpace.packages.size();

        addSpaceFilterChip(filterRow, "all", "全部 " + cAll, UiKit.ACCENT_BRAND, 0);
        addSpaceFilterChip(filterRow, "clone", "双开 " + cClone, UiKit.ACCENT_CLONE, dp(6));
        addSpaceFilterChip(filterRow, "managed", "工作 " + cWork, UiKit.ACCENT_WORK, dp(6));
        addSpaceFilterChip(filterRow, "private",
                vaultLocked ? "私密 🔒" : ("私密 " + cPriv),
                UiKit.ACCENT_VAULT, dp(6));
        contentContainer.addView(filterRow);

        // If user filtered to Private while locked, show sleek unlock card
        if ("private".equals(spaceFilter) && vaultLocked) {
            LinearLayout lockCard = makeCard(0xFF17112B, 0xFF6D28D9);
            lockCard.setGravity(Gravity.CENTER_HORIZONTAL);
            lockCard.setPadding(dp(20), dp(26), dp(20), dp(26));

            TextView lockTitle = new TextView(this);
            lockTitle.setText("🔒 隐私空间已加密保护");
            lockTitle.setTextColor(UiKit.TEXT_PRIMARY);
            lockTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            lockTitle.setTypeface(Typeface.DEFAULT_BOLD);
            lockCard.addView(lockTitle);

            TextView lockSub = new TextView(this);
            lockSub.setText("验证独立数字密码后即可查看与启动私密分身");
            lockSub.setTextColor(UiKit.TEXT_SECONDARY);
            lockSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            lockSub.setPadding(0, dp(6), 0, dp(16));
            lockCard.addView(lockSub);

            TextView btnUnlock = makePrimaryButton("输入密码解锁", UiKit.ACCENT_VAULT, 0xFF6366F1);
            btnUnlock.setOnClickListener(v -> promptUnlockVaultSession(vaultPin));
            lockCard.addView(btnUnlock);
            contentContainer.addView(lockCard);
            return;
        }

        // Filter active cloned apps
        List<TwinEngineClient.ClonedInstance> visibleList = new ArrayList<>();
        for (TwinEngineClient.ClonedInstance ci : snapshot.clonedInstances) {
            if ("private".equals(ci.spaceKey) && vaultLocked) continue;
            if (!"all".equals(spaceFilter) && !spaceFilter.equals(ci.spaceKey)) continue;
            visibleList.add(ci);
        }

        if (visibleList.isEmpty()) {
            LinearLayout emptyCard = makeCard(UiKit.BG_CARD, UiKit.STROKE_CARD);
            emptyCard.setGravity(Gravity.CENTER_HORIZONTAL);
            emptyCard.setPadding(dp(22), dp(30), dp(22), dp(28));

            ImageView emptyLogo = new ImageView(this);
            emptyLogo.setImageResource(R.drawable.ic_brand_logo);
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(dp(56), dp(56));
            elp.bottomMargin = dp(12);
            emptyCard.addView(emptyLogo, elp);

            TextView eTitle = new TextView(this);
            eTitle.setText("all".equals(spaceFilter) ? "还没有开启应用分身" : "该空间暂无分身应用");
            eTitle.setTextColor(UiKit.TEXT_PRIMARY);
            eTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            eTitle.setTypeface(Typeface.DEFAULT_BOLD);
            emptyCard.addView(eTitle);

            TextView eSub = new TextView(this);
            eSub.setText("支持微信、小红书、WhatsApp、微博、企业微信等第三方应用秒级双开，多个账号互不干扰。");
            eSub.setTextColor(UiKit.TEXT_SECONDARY);
            eSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            eSub.setGravity(Gravity.CENTER);
            eSub.setPadding(dp(8), dp(8), dp(8), dp(18));
            emptyCard.addView(eSub);

            TextView btnGoAdd = makePrimaryButton("+ 立即添加应用分身", UiKit.ACCENT_CLONE, 0xFF06B6D4);
            btnGoAdd.setOnClickListener(v -> switchTab(TAB_ADD_CLONE));
            emptyCard.addView(btnGoAdd);
            contentContainer.addView(emptyCard);
            return;
        }

        // Render sleek, breathable Clone Cards
        for (final TwinEngineClient.ClonedInstance ci : visibleList) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(15), dp(14), dp(13), dp(14));
            card.setBackground(UiKit.rippleSurface(UiKit.BG_CARD, UiKit.STROKE_CARD, dp(1), dp(18)));
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.bottomMargin = dp(10);
            card.setLayoutParams(cLp);

            // Tapping anywhere on the card launches the cloned app directly!
            card.setOnClickListener(v -> launchInstance(ci, false));

            // 1. Badged App Icon
            ImageView iconView = new ImageView(this);
            Bitmap badged = TwinEngineClient.renderBadgedBitmap(ci.baseIcon, ci.badgeSymbol, ci.badgeColor);
            iconView.setImageBitmap(badged);
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(50), dp(50));
            iconLp.rightMargin = dp(13);
            iconView.setLayoutParams(iconLp);

            // 2. Title + Space Pill + Clean Human Status
            LinearLayout infoCol = new LinearLayout(this);
            infoCol.setOrientation(LinearLayout.VERTICAL);
            infoCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            LinearLayout titleRow = new LinearLayout(this);
            titleRow.setOrientation(LinearLayout.HORIZONTAL);
            titleRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView nameTv = new TextView(this);
            nameTv.setText(ci.label);
            nameTv.setTextColor(UiKit.TEXT_PRIMARY);
            nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            nameTv.setTypeface(Typeface.DEFAULT_BOLD);
            nameTv.setSingleLine(true);
            nameTv.setEllipsize(TextUtils.TruncateAt.END);
            titleRow.addView(nameTv);

            TextView spacePill = new TextView(this);
            spacePill.setText(ci.shortTag != null ? ci.shortTag : "双开");
            spacePill.setTextColor(ci.badgeColor);
            spacePill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            spacePill.setTypeface(Typeface.DEFAULT_BOLD);
            spacePill.setPadding(dp(7), dp(2), dp(7), dp(2));
            int alphaBg = (ci.badgeColor & 0x00FFFFFF) | 0x22000000;
            int alphaStroke = (ci.badgeColor & 0x00FFFFFF) | 0x55000000;
            spacePill.setBackground(UiKit.shape(alphaBg, alphaStroke, dp(1), dp(6)));
            LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            spLp.leftMargin = dp(7);
            spacePill.setLayoutParams(spLp);
            titleRow.addView(spacePill);
            infoCol.addView(titleRow);

            TextView stateTv = new TextView(this);
            if (ci.isOfficialCompanion) {
                if (ci.runningPid > 0) {
                    stateTv.setText("● 正在运行 · 主空间官方双开零封号");
                    stateTv.setTextColor(0xFF34D399);
                } else {
                    stateTv.setText("官方独立双开就绪 · 点击秒开");
                    stateTv.setTextColor(0xFF6EE7B7);
                }
            } else if (!ci.spaceRunning) {
                stateTv.setText("🌙 免打扰休眠中 · 点击自动唤醒");
                stateTv.setTextColor(0xFF93C5FD);
            } else if (ci.runningPid > 0) {
                stateTv.setText("● 正在运行");
                stateTv.setTextColor(0xFF34D399);
            } else {
                stateTv.setText("待机省电中 · 点击秒开");
                stateTv.setTextColor(UiKit.TEXT_MUTED);
            }
            stateTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            stateTv.setPadding(0, dp(4), 0, 0);
            infoCol.addView(stateTv);

            // 3. Clean Right Controls: "打开" Pill + "⋯" Bottom-Sheet Trigger
            TextView openBtn = new TextView(this);
            openBtn.setText("打开");
            openBtn.setTextColor(Color.WHITE);
            openBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            openBtn.setTypeface(Typeface.DEFAULT_BOLD);
            openBtn.setPadding(dp(15), dp(7.5f), dp(15), dp(7.5f));
            openBtn.setBackground(UiKit.rippleSurface(ci.badgeColor, 0, 0, dp(14)));
            openBtn.setOnClickListener(v -> launchInstance(ci, false));

            FrameLayout moreBtn = new FrameLayout(this);
            LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(dp(36), dp(36));
            mLp.leftMargin = dp(8);
            moreBtn.setLayoutParams(mLp);
            moreBtn.setBackground(UiKit.rippleSurface(UiKit.BG_ELEVATED, UiKit.STROKE_CARD, dp(1), dp(18)));
            ImageView dotsIv = new ImageView(this);
            dotsIv.setImageDrawable(UiKit.navIcon(this, UiKit.ICON_MORE_DOTS, UiKit.TEXT_SECONDARY, 18));
            moreBtn.addView(dotsIv, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
            moreBtn.setOnClickListener(v -> showCloneActionSheet(ci));

            card.addView(iconView);
            card.addView(infoCol);
            card.addView(openBtn);
            card.addView(moreBtn);
            contentContainer.addView(card);
        }

        // Bottom Quick CTA Card to Add More Clones
        LinearLayout addMoreCard = new LinearLayout(this);
        addMoreCard.setOrientation(LinearLayout.HORIZONTAL);
        addMoreCard.setGravity(Gravity.CENTER);
        addMoreCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        addMoreCard.setBackground(UiKit.rippleSurface(0xFF0E1626, 0xFF253654, dp(1), dp(16)));
        LinearLayout.LayoutParams amLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        amLp.topMargin = dp(4);
        addMoreCard.setLayoutParams(amLp);

        TextView addMoreTv = new TextView(this);
        addMoreTv.setText("+ 添加新的应用分身");
        addMoreTv.setTextColor(0xFF60A5FA);
        addMoreTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        addMoreTv.setTypeface(Typeface.DEFAULT_BOLD);
        addMoreCard.addView(addMoreTv);
        addMoreCard.setOnClickListener(v -> switchTab(TAB_ADD_CLONE));
        contentContainer.addView(addMoreCard);
    }

    private void addSpaceFilterChip(LinearLayout parent, final String key, String text, int accentColor, int leftMarginPx) {
        boolean selected = key.equals(spaceFilter);
        TextView chip = new TextView(this);
        chip.setText(text);
        chip.setGravity(Gravity.CENTER);
        chip.setSingleLine(true);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        chip.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        chip.setPadding(dp(6), dp(8.5f), dp(6), dp(8.5f));
        if (selected) {
            int bg = (accentColor & 0x00FFFFFF) | 0x2E000000;
            chip.setTextColor(Color.WHITE);
            chip.setBackground(UiKit.rippleSurface(bg, accentColor, dp(1.2f), dp(12)));
        } else {
            chip.setTextColor(UiKit.TEXT_SECONDARY);
            chip.setBackground(UiKit.rippleSurface(UiKit.BG_CARD, UiKit.STROKE_SUBTLE, dp(1), dp(12)));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = leftMarginPx;
        chip.setLayoutParams(lp);
        chip.setOnClickListener(v -> {
            spaceFilter = key;
            renderContent();
        });
        parent.addView(chip);
    }

    /**
     * Rounded Bottom Sheet for managing a single active cloned instance (zero clipped buttons!).
     */
    private void showCloneActionSheet(final TwinEngineClient.ClonedInstance ci) {
        final UiKit.SheetHandle sh = UiKit.createBottomSheet(this);
        LinearLayout body = sh.body;

        // Sheet Header: Badged Icon + Title + Space Description
        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.setPadding(dp(4), dp(2), dp(4), dp(14));

        ImageView iv = new ImageView(this);
        iv.setImageBitmap(TwinEngineClient.renderBadgedBitmap(ci.baseIcon, ci.badgeSymbol, ci.badgeColor));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(48), dp(48));
        ilp.rightMargin = dp(12);
        hdr.addView(iv, ilp);

        LinearLayout meta = new LinearLayout(this);
        meta.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(ci.label + " · " + ci.spaceTag);
        t.setTextColor(UiKit.TEXT_PRIMARY);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        meta.addView(t);

        TextView sub = new TextView(this);
        sub.setText(ci.runningPid > 0 ? "独立进程正在运行中" : "当前处于省电待机状态");
        sub.setTextColor(UiKit.TEXT_SECONDARY);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        sub.setPadding(0, dp(2), 0, 0);
        meta.addView(sub);
        hdr.addView(meta);
        body.addView(hdr);

        addSheetActionRow(body, "🚀  立即启动分身", "单独打开该分身账号", UiKit.TEXT_PRIMARY, v -> {
            sh.dialog.dismiss();
            launchInstance(ci, false);
        });

        addSheetActionRow(body, "⚡  主号与分身同屏双开", "同时唤醒主空间原版应用与当前分身", 0xFF93C5FD, v -> {
            sh.dialog.dismiss();
            launchInstance(ci, true);
        });

        addSheetActionRow(body, "📌  添加快捷图标到桌面", "在手机桌面生成带「" + ci.badgeSymbol + "」角标的独立图标", 0xFFFDE68A, v -> {
            sh.dialog.dismiss();
            boolean ok = TwinEngineClient.pinBadgedShortcut(
                    MainActivity.this,
                    ci.packageName,
                    ci.label,
                    ci.baseIcon,
                    ci.userId,
                    ci.spaceKey,
                    ci.badgeSymbol,
                    ci.badgeColor
            );
            Toast.makeText(MainActivity.this,
                    ok ? "已发送「" + ci.label + "」分身图标到手机桌面" : "当前桌面不支持快捷方式固定",
                    Toast.LENGTH_SHORT).show();
        });

        if (ci.runningPid > 0 && snapshot.helperOnline) {
            addSheetActionRow(body, "⏹  结束后台进程", "关闭后台驻留，立即释放运行内存", 0xFFFBBF24, v -> {
                sh.dialog.dismiss();
                stopCloneProcess(ci);
            });
        }

        addSheetActionRow(body, "🗑  卸载该分身", "仅移除此分身数据，主空间原应用 100% 不受影响", 0xFFF87171, v -> {
            sh.dialog.dismiss();
            confirmRemoveClone(ci);
        });

        sh.dialog.show();
    }

    private void addSheetActionRow(LinearLayout parent, String title, String subtitle, int titleColor, View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(15), dp(12), dp(15), dp(12));
        row.setBackground(UiKit.rippleSurface(UiKit.BG_ELEVATED, UiKit.STROKE_SUBTLE, dp(1), dp(14)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        row.setLayoutParams(lp);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(titleColor);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(t);

        if (subtitle != null && !subtitle.isEmpty()) {
            TextView s = new TextView(this);
            s.setText(subtitle);
            s.setTextColor(UiKit.TEXT_SECONDARY);
            s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            s.setPadding(dp(22), dp(2), 0, 0);
            row.addView(s);
        }
        row.setOnClickListener(onClick);
        parent.addView(row);
    }

    // =========================================================================
    // TAB 1: 添加分身 (Search + Category Chips + 1-Tap Twin + Multi-Space Sheet)
    // =========================================================================
    private void renderAddCloneTab() {
        // 1. Sleek Search Input Bar with Search Icon & Clear Button
        LinearLayout searchBox = new LinearLayout(this);
        searchBox.setOrientation(LinearLayout.HORIZONTAL);
        searchBox.setGravity(Gravity.CENTER_VERTICAL);
        searchBox.setPadding(dp(13), dp(3), dp(10), dp(3));
        searchBox.setBackground(UiKit.shape(UiKit.BG_CARD, UiKit.STROKE_CARD, dp(1), dp(14)));

        ImageView sIcon = new ImageView(this);
        sIcon.setImageDrawable(UiKit.navIcon(this, UiKit.ICON_SEARCH, UiKit.TEXT_MUTED, 18));
        LinearLayout.LayoutParams siLp = new LinearLayout.LayoutParams(dp(18), dp(18));
        siLp.rightMargin = dp(9);
        searchBox.addView(sIcon, siLp);

        final EditText searchInput = new EditText(this);
        searchInput.setHint("搜索应用名称（如 微信、小红书、WhatsApp）");
        searchInput.setHintTextColor(UiKit.TEXT_MUTED);
        searchInput.setTextColor(UiKit.TEXT_PRIMARY);
        searchInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        searchInput.setSingleLine(true);
        searchInput.setText(searchQuery);
        searchInput.setBackground(null);
        searchInput.setPadding(0, dp(9), 0, dp(9));
        searchInput.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        searchBox.addView(searchInput);

        final TextView clearBtn = new TextView(this);
        clearBtn.setText("✕");
        clearBtn.setTextColor(UiKit.TEXT_SECONDARY);
        clearBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        clearBtn.setPadding(dp(8), dp(4), dp(8), dp(4));
        clearBtn.setVisibility(searchQuery.isEmpty() ? View.GONE : View.VISIBLE);
        clearBtn.setOnClickListener(v -> {
            searchQuery = "";
            searchInput.setText("");
        });
        searchBox.addView(clearBtn);
        contentContainer.addView(searchBox);

        // 2. Category Quick Filter Chips
        HorizontalScrollView catHsv = new HorizontalScrollView(this);
        catHsv.setHorizontalScrollBarEnabled(false);
        catHsv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chLp.topMargin = dp(10);
        chLp.bottomMargin = dp(10);
        catHsv.setLayoutParams(chLp);

        final LinearLayout catRow = new LinearLayout(this);
        catRow.setOrientation(LinearLayout.HORIZONTAL);
        catHsv.addView(catRow);
        contentContainer.addView(catHsv);

        final LinearLayout listHolder = new LinearLayout(this);
        listHolder.setOrientation(LinearLayout.VERTICAL);
        contentContainer.addView(listHolder);

        final Runnable rebuildCatalog = () -> {
            catRow.removeAllViews();
            String[] cats = new String[]{"全部", "社交聊天", "办公协作", "生活消费", "影音内容", "AI 与工具"};
            for (final String c : cats) {
                boolean active = c.equals(selectedCategory);
                TextView chip = new TextView(this);
                chip.setText(c);
                chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                chip.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                chip.setTextColor(active ? Color.WHITE : UiKit.TEXT_SECONDARY);
                chip.setPadding(dp(13), dp(6.5f), dp(13), dp(6.5f));
                chip.setBackground(active
                        ? UiKit.rippleSurface(UiKit.ACCENT_BRAND, UiKit.ACCENT_BRAND, 0, dp(16))
                        : UiKit.rippleSurface(UiKit.BG_CARD, UiKit.STROKE_SUBTLE, dp(1), dp(16)));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                clp.rightMargin = dp(7);
                chip.setLayoutParams(clp);
                chip.setOnClickListener(v -> {
                    selectedCategory = c;
                    renderContent();
                });
                catRow.addView(chip);
            }
            populateInstallableList(listHolder, searchQuery, selectedCategory);
        };

        rebuildCatalog.run();

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                searchQuery = s != null ? s.toString().trim() : "";
                clearBtn.setVisibility(searchQuery.isEmpty() ? View.GONE : View.VISIBLE);
                populateInstallableList(listHolder, searchQuery, selectedCategory);
            }
        });
    }

    private void populateInstallableList(LinearLayout holder, String query, String category) {
        holder.removeAllViews();

        // Subtle pure-mode header banner
        TextView pureHint = new TextView(this);
        pureHint.setText("🛡️ 已自动过滤系统自带应用 · 点击应用可配置多空间");
        pureHint.setTextColor(UiKit.TEXT_MUTED);
        pureHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        pureHint.setSingleLine(true);
        pureHint.setPadding(dp(4), 0, dp(4), dp(10));
        holder.addView(pureHint);

        String lower = query.toLowerCase();
        int shown = 0;
        for (final TwinEngineClient.AppEntry app : snapshot.installableApps) {
            if (!"全部".equals(category) && !category.equals(app.category)) {
                continue;
            }
            if (!lower.isEmpty()
                    && !app.label.toLowerCase().contains(lower)
                    && !app.packageName.toLowerCase().contains(lower)) {
                continue;
            }
            shown++;

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(12.5f), dp(12), dp(12.5f));
            row.setBackground(UiKit.rippleSurface(UiKit.BG_CARD, UiKit.STROKE_SUBTLE, dp(1), dp(16)));
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.bottomMargin = dp(9);
            row.setLayoutParams(rLp);

            // Tapping the row opens the full 3-Space Placement Bottom Sheet
            row.setOnClickListener(v -> showMultiSpacePickerSheet(app));

            ImageView iv = new ImageView(this);
            if (app.icon != null) iv.setImageDrawable(app.icon);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(46), dp(46));
            ilp.rightMargin = dp(12);
            row.addView(iv, ilp);

            LinearLayout meta = new LinearLayout(this);
            meta.setOrientation(LinearLayout.VERTICAL);
            meta.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView lb = new TextView(this);
            lb.setText(app.label);
            lb.setTextColor(UiKit.TEXT_PRIMARY);
            lb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
            lb.setTypeface(Typeface.DEFAULT_BOLD);
            lb.setSingleLine(true);
            lb.setEllipsize(TextUtils.TruncateAt.END);
            meta.addView(lb);

            List<String> activeSpaces = new ArrayList<>();
            if (app.companionTwinActive) activeSpaces.add("官方独立双开已开启");
            if (app.cloneUserId > 0) activeSpaces.add("双开已开启");
            if (app.managedUserId > 0) activeSpaces.add("工作已开启");
            if (app.privateUserId > 0) activeSpaces.add("私密已开启");

            TextView subTv = new TextView(this);
            if (!activeSpaces.isEmpty()) {
                subTv.setText("✓ " + TextUtils.join(" · ", activeSpaces));
                subTv.setTextColor(0xFF34D399);
            } else {
                subTv.setText(app.category + " · 支持独立多账号");
                subTv.setTextColor(UiKit.TEXT_MUTED);
            }
            subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            subTv.setPadding(0, dp(3), 0, 0);
            meta.addView(subTv);
            row.addView(meta);

            // Right side: 1-Tap Quick Twin (or Open when already cloned in standalone/clone/companion space) + "更多/管理"
            final boolean isCompanionReady = app.companionTwinActive;
            final int activeClonedUid = isCompanionReady ? 0 : (snapshot.helperOnline
                    ? app.cloneUserId
                    : (app.managedUserId > 0 ? app.managedUserId : app.cloneUserId));
            final String launchTargetPkg = isCompanionReady
                    ? TwinEngineClient.PKG_WHATSAPP_COMPANION
                    : app.packageName;

            if (!isCompanionReady && activeClonedUid <= 0) {
                TextView quickTwin = new TextView(this);
                quickTwin.setText("+ 双开");
                quickTwin.setTextColor(Color.WHITE);
                quickTwin.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                quickTwin.setTypeface(Typeface.DEFAULT_BOLD);
                quickTwin.setPadding(dp(13), dp(7), dp(13), dp(7));
                quickTwin.setBackground(UiKit.rippleSurface(UiKit.ACCENT_CLONE, 0, 0, dp(12)));
                quickTwin.setOnClickListener(v -> performCloneApp(snapshot.cloneSpace.userId, "clone", app));
                row.addView(quickTwin);
            } else {
                TextView quickOpen = new TextView(this);
                quickOpen.setText("打开");
                quickOpen.setTextColor(Color.WHITE);
                quickOpen.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                quickOpen.setTypeface(Typeface.DEFAULT_BOLD);
                quickOpen.setPadding(dp(13), dp(7), dp(13), dp(7));
                quickOpen.setBackground(UiKit.rippleSurface(UiKit.ACCENT_BRAND, 0, 0, dp(12)));
                quickOpen.setOnClickListener(v -> {
                    bgPool.submit(() -> {
                        final boolean ok = TwinEngineClient.launchClonedApp(MainActivity.this, activeClonedUid, launchTargetPkg, false);
                        runOnUiThread(() -> {
                            if (!ok) {
                                Toast.makeText(MainActivity.this, "无法直接唤醒，请检查分身空间是否处于休眠状态", Toast.LENGTH_SHORT).show();
                            }
                        });
                    });
                });
                row.addView(quickOpen);
            }

            TextView moreSpaceBtn = new TextView(this);
            moreSpaceBtn.setText((isCompanionReady || activeClonedUid > 0) ? "管理空间" : "更多 ▾");
            moreSpaceBtn.setTextColor((isCompanionReady || activeClonedUid > 0) ? 0xFF93C5FD : UiKit.TEXT_SECONDARY);
            moreSpaceBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            moreSpaceBtn.setTypeface(Typeface.DEFAULT_BOLD);
            moreSpaceBtn.setPadding(dp(11), dp(7), dp(11), dp(7));
            moreSpaceBtn.setBackground(UiKit.rippleSurface(UiKit.BG_ELEVATED, UiKit.STROKE_CARD, dp(1), dp(12)));
            LinearLayout.LayoutParams msLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            msLp.leftMargin = dp(7);
            moreSpaceBtn.setLayoutParams(msLp);
            moreSpaceBtn.setOnClickListener(v -> showMultiSpacePickerSheet(app));
            row.addView(moreSpaceBtn);

            holder.addView(row);
        }

        if (shown == 0) {
            LinearLayout empty = makeCard(UiKit.BG_CARD, UiKit.STROKE_SUBTLE);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(20), dp(28), dp(20), dp(28));
            TextView none = new TextView(this);
            none.setText(lower.isEmpty() ? "该分类下暂无第三方应用" : "未找到包含「" + query + "」的第三方应用");
            none.setTextColor(UiKit.TEXT_SECONDARY);
            none.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            empty.addView(none);
            holder.addView(empty);
        }
    }

    /**
     * Sleek Multi-Space Placement Bottom Sheet for any installed 3rd-party app.
     */
    private void showMultiSpacePickerSheet(final TwinEngineClient.AppEntry app) {
        if (snapshot != null && snapshot.oemCrossUserPkgBug
                && TwinEngineClient.PKG_WHATSAPP.equals(app.packageName)) {
            showWhatsappSafeDualOpenSheet(app);
            return;
        }
        final UiKit.SheetHandle sh = UiKit.createBottomSheet(this);
        LinearLayout body = sh.body;

        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.setPadding(dp(4), dp(2), dp(4), dp(14));

        ImageView iv = new ImageView(this);
        if (app.icon != null) iv.setImageDrawable(app.icon);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(46), dp(46));
        ilp.rightMargin = dp(12);
        hdr.addView(iv, ilp);

        LinearLayout meta = new LinearLayout(this);
        meta.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText("为「" + app.label + "」配置分身空间");
        t.setTextColor(UiKit.TEXT_PRIMARY);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        meta.addView(t);

        TextView sub = new TextView(this);
        sub.setText("最多可同时开启 3 个独立分身舱，与原账号完全独立");
        sub.setTextColor(UiKit.TEXT_SECONDARY);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        sub.setPadding(0, dp(2), 0, 0);
        meta.addView(sub);
        hdr.addView(meta);
        body.addView(hdr);

        addSpaceOptionInSheet(body, sh.dialog, app, snapshot.cloneSpace, app.cloneUserId,
                "应用双开 · 日常副号首选", "与主空间共享相册与通讯录，发图选联系人零阻碍");

        addSpaceOptionInSheet(body, sh.dialog, app, snapshot.managedSpace, app.managedUserId,
                "工作空间 · 公私物理隔离", "独立存储与通讯录，支持下班一键休眠静音");

        addSpaceOptionInSheet(body, sh.dialog, app, snapshot.privateSpace, app.privateUserId,
                "隐私空间 · 密码上锁隐身", "支持独立密码保护，锁定后从桌面与通知彻底隐藏");

        if (app.cloneUserId <= 0 || app.managedUserId <= 0 || app.privateUserId <= 0) {
            TextView btnQuad = makePrimaryButton("⚡ 一键开启全部三个分身空间", UiKit.ACCENT_BRAND, 0xFF6366F1);
            LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            qLp.topMargin = dp(6);
            btnQuad.setLayoutParams(qLp);
            btnQuad.setOnClickListener(v -> {
                sh.dialog.dismiss();
                performQuadClone(app);
            });
            body.addView(btnQuad);
        }

        sh.dialog.show();
    }

    private void addSpaceOptionInSheet(
            LinearLayout parent,
            final Dialog dlg,
            final TwinEngineClient.AppEntry app,
            final TwinEngineClient.SpaceStatus space,
            final int installedUserId,
            String title,
            String desc
    ) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(14), dp(13), dp(13), dp(13));
        int stroke = installedUserId > 0 ? space.badgeColor : UiKit.STROKE_SUBTLE;
        card.setBackground(UiKit.shape(UiKit.BG_ELEVATED, stroke, dp(1), dp(15)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(9);
        card.setLayoutParams(lp);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(UiKit.TEXT_PRIMARY);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        info.addView(t);

        TextView d = new TextView(this);
        d.setText(desc);
        d.setTextColor(UiKit.TEXT_SECONDARY);
        d.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        d.setPadding(0, dp(3), dp(8), 0);
        info.addView(d);
        card.addView(info);

        if (installedUserId > 0) {
            TextView openBtn = new TextView(this);
            openBtn.setText("打开");
            openBtn.setTextColor(Color.WHITE);
            openBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            openBtn.setTypeface(Typeface.DEFAULT_BOLD);
            openBtn.setPadding(dp(14), dp(7), dp(14), dp(7));
            openBtn.setBackground(UiKit.rippleSurface(space.badgeColor, 0, 0, dp(12)));
            openBtn.setOnClickListener(v -> {
                dlg.dismiss();
                bgPool.submit(() -> {
                    final boolean ok = TwinEngineClient.launchClonedApp(MainActivity.this, installedUserId, app.packageName, false);
                    if (!ok) {
                        runOnUiThread(() -> Toast.makeText(MainActivity.this, "无法直接唤醒，请确认所在空间未被锁定", Toast.LENGTH_SHORT).show());
                    }
                });
            });
            card.addView(openBtn);
        } else {
            TextView addBtn = new TextView(this);
            addBtn.setText("+ 开启");
            addBtn.setTextColor(space.badgeColor);
            addBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            addBtn.setTypeface(Typeface.DEFAULT_BOLD);
            addBtn.setPadding(dp(13), dp(7), dp(13), dp(7));
            int tintBg = (space.badgeColor & 0x00FFFFFF) | 0x1F000000;
            addBtn.setBackground(UiKit.rippleSurface(tintBg, space.badgeColor, dp(1), dp(12)));
            addBtn.setOnClickListener(v -> {
                dlg.dismiss();
                performCloneApp(space.userId, space.spaceKey, app);
            });
            card.addView(addBtn);
        }

        parent.addView(card);
    }

    // =========================================================================
    // TAB 2: 空间管理 (Clean 3-Space Control Center + Purity Guard)
    // =========================================================================
    private void renderSpacesTab() {
        // 1. Summary Metrics Strip
        LinearLayout summaryRow = new LinearLayout(this);
        summaryRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.bottomMargin = dp(12);
        summaryRow.setLayoutParams(sLp);

        int activeSpaceCnt = (snapshot.cloneSpace.exists && snapshot.cloneSpace.running ? 1 : 0)
                + (snapshot.managedSpace.exists && snapshot.managedSpace.running ? 1 : 0)
                + (snapshot.privateSpace.exists && snapshot.privateSpace.running ? 1 : 0);

        addMetricTile(summaryRow, String.valueOf(snapshot.clonedInstances.size()), "已开分身应用", 0xFF34D399, 0);
        addMetricTile(summaryRow, activeSpaceCnt + " / 3", "运行中空间", 0xFF60A5FA, dp(8));
        addMetricTile(summaryRow, "0 残留", "系统应用纯净度", 0xFFA78BFA, dp(8));
        contentContainer.addView(summaryRow);

        // 2. Three Space Control Cards
        contentContainer.addView(buildSpaceManagementCard(snapshot.cloneSpace));
        contentContainer.addView(buildSpaceManagementCard(snapshot.managedSpace));
        contentContainer.addView(buildSpaceManagementCard(snapshot.privateSpace));

        // 3. System Purity Protection Card
        LinearLayout pureCard = makeCard(UiKit.BG_CARD, UiKit.STROKE_SUBTLE);
        LinearLayout pTop = new LinearLayout(this);
        pTop.setOrientation(LinearLayout.HORIZONTAL);
        pTop.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout pCol = new LinearLayout(this);
        pCol.setOrientation(LinearLayout.VERTICAL);
        pCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView pTitle = new TextView(this);
        pTitle.setText("🛡️ 桌面纯净保护已开启");
        pTitle.setTextColor(UiKit.TEXT_PRIMARY);
        pTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        pTitle.setTypeface(Typeface.DEFAULT_BOLD);
        pCol.addView(pTitle);

        TextView pDesc = new TextView(this);
        pDesc.setText("永久禁止相机、图库、浏览器、设置等系统自带应用产生多余双开图标，确保手机桌面干净整洁。");
        pDesc.setTextColor(UiKit.TEXT_SECONDARY);
        pDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        pDesc.setPadding(0, dp(4), dp(10), 0);
        pCol.addView(pDesc);
        pTop.addView(pCol);

        TextView cleanBtn = new TextView(this);
        cleanBtn.setText("一键巡检");
        cleanBtn.setTextColor(0xFF34D399);
        cleanBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        cleanBtn.setTypeface(Typeface.DEFAULT_BOLD);
        cleanBtn.setPadding(dp(13), dp(8), dp(13), dp(8));
        cleanBtn.setBackground(UiKit.rippleSurface(0xFF0A2E24, 0xFF10B981, dp(1), dp(12)));
        cleanBtn.setOnClickListener(v -> purgeSystemClonesNow());
        pTop.addView(cleanBtn);

        pureCard.addView(pTop);
        contentContainer.addView(pureCard);
    }

    private void addMetricTile(LinearLayout parent, String value, String label, int valueColor, int leftMarginPx) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
        tile.setPadding(dp(8), dp(13), dp(8), dp(13));
        tile.setBackground(UiKit.shape(UiKit.BG_CARD, UiKit.STROKE_SUBTLE, dp(1), dp(15)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = leftMarginPx;
        tile.setLayoutParams(lp);

        TextView vTv = new TextView(this);
        vTv.setText(value);
        vTv.setGravity(Gravity.CENTER);
        vTv.setTextColor(valueColor);
        vTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        vTv.setTypeface(Typeface.DEFAULT_BOLD);
        tile.addView(vTv);

        TextView lTv = new TextView(this);
        lTv.setText(label);
        lTv.setGravity(Gravity.CENTER);
        lTv.setTextColor(UiKit.TEXT_MUTED);
        lTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        lTv.setPadding(0, dp(3), 0, 0);
        tile.addView(lTv);

        parent.addView(tile);
    }

    private View buildSpaceManagementCard(final TwinEngineClient.SpaceStatus sp) {
        LinearLayout card = makeCard(UiKit.BG_CARD, sp.exists ? UiKit.STROKE_CARD : UiKit.STROKE_SUBTLE);

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        // Colored accent dot + Space Title
        View dot = new View(this);
        dot.setBackground(UiKit.shape(sp.badgeColor, 0, 0, dp(5)));
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(dp(10), dp(10));
        dLp.rightMargin = dp(8);
        topRow.addView(dot, dLp);

        TextView title = new TextView(this);
        title.setText(sp.title);
        title.setTextColor(UiKit.TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        topRow.addView(title);

        TextView badge = new TextView(this);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setPadding(dp(9), dp(3.5f), dp(9), dp(3.5f));
        if (!sp.exists) {
            badge.setText("待启用");
            badge.setTextColor(UiKit.TEXT_MUTED);
            badge.setBackground(UiKit.shape(UiKit.BG_ELEVATED, UiKit.STROKE_SUBTLE, dp(1), dp(10)));
        } else if (sp.running) {
            badge.setText("运行中 · " + sp.packages.size() + " 款应用");
            badge.setTextColor(0xFF34D399);
            badge.setBackground(UiKit.shape(0xFF0A2E24, 0xFF10B981, dp(1), dp(10)));
        } else {
            badge.setText("已休眠锁定");
            badge.setTextColor(0xFFC084FC);
            badge.setBackground(UiKit.shape(0xFF281246, 0xFF8B5CF6, dp(1), dp(10)));
        }
        topRow.addView(badge);
        card.addView(topRow);

        TextView desc = new TextView(this);
        desc.setText(sp.subtitle);
        desc.setTextColor(UiKit.TEXT_SECONDARY);
        desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        desc.setPadding(0, dp(7), 0, dp(12));
        card.addView(desc);

        // Action Buttons Row (Fits cleanly with zero overflow!)
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);

        if (!sp.exists) {
            TextView btnInit = makeActionChip("立即启用空间", sp.badgeColor, Color.WHITE, sp.badgeColor, 0);
            btnInit.setOnClickListener(v -> ensureSingleSpace(sp.spaceKey));
            actions.addView(btnInit);
        } else {
            TextView btnAdd = makeActionChip("+ 添加应用", UiKit.BG_ELEVATED, UiKit.TEXT_PRIMARY, UiKit.STROKE_CARD, 0);
            btnAdd.setOnClickListener(v -> switchTab(TAB_ADD_CLONE));
            actions.addView(btnAdd);

            if ("managed".equals(sp.spaceKey)) {
                String label = sp.running ? "🌙 下班一键免打扰" : "☀️ 恢复空间运行";
                int fg = sp.running ? 0xFF93C5FD : 0xFF34D399;
                TextView btnSleep = makeActionChip(label, UiKit.BG_ELEVATED, fg, UiKit.STROKE_CARD, dp(8));
                btnSleep.setOnClickListener(v -> toggleSpaceRunning(sp));
                actions.addView(btnSleep);
            } else if ("private".equals(sp.spaceKey)) {
                String label = sp.running ? "🔒 锁定并隐身" : "🔓 唤醒隐私空间";
                int fg = sp.running ? 0xFFD8B4FE : 0xFF34D399;
                TextView btnLock = makeActionChip(label, UiKit.BG_ELEVATED, fg, UiKit.STROKE_CARD, dp(8));
                btnLock.setOnClickListener(v -> toggleSpaceRunning(sp));
                actions.addView(btnLock);

                TextView btnPin = makeActionChip("🔑 密码设置", UiKit.BG_ELEVATED, UiKit.TEXT_SECONDARY, UiKit.STROKE_CARD, dp(8));
                btnPin.setOnClickListener(v -> showConfigureVaultPinDialog());
                actions.addView(btnPin);
            }
        }

        card.addView(actions);
        return card;
    }

    private TextView makeActionChip(String text, int bg, int textColor, int stroke, int leftMarginPx) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(textColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(12), dp(7.5f), dp(12), dp(7.5f));
        tv.setBackground(UiKit.rippleSurface(bg, stroke, dp(1), dp(11)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = leftMarginPx;
        tv.setLayoutParams(lp);
        return tv;
    }

    // =========================================================================
    // TAB 3: 智能顾问 (AI Multi-Space Planner & Friendly FAQ)
    // =========================================================================
    private void renderAdvisorTab() {
        // 1. AI Space Planner Hero Card
        LinearLayout aiCard = makeCard(0xFF10192E, 0xFF2563EB);

        TextView badge = new TextView(this);
        badge.setText("TWINSPACE AI 智能空间规划");
        badge.setTextColor(0xFF60A5FA);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        aiCard.addView(badge);

        TextView title = new TextView(this);
        title.setText("不确定应用该放哪个分身空间？");
        title.setTextColor(UiKit.TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, dp(4), 0, dp(8));
        aiCard.addView(title);

        TextView body = new TextView(this);
        if (aiLoading) {
            body.setText("正在结合你手机上已安装的应用生成专属分身建议，请稍候...");
        } else if (cachedAiAdvice.isEmpty()) {
            body.setText("点击下方按钮，智能顾问将根据你本机安装的社交、办公与工具应用，推荐最省心省电的分身摆放方案。");
        } else {
            body.setText(cachedAiAdvice);
        }
        body.setTextColor(cachedAiAdvice.isEmpty() ? UiKit.TEXT_SECONDARY : UiKit.TEXT_PRIMARY);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        body.setLineSpacing(dp(3), 1.05f);
        body.setPadding(0, 0, 0, dp(14));
        aiCard.addView(body);

        TextView btnAi = makePrimaryButton(
                aiLoading ? "正在智能分析..." : (cachedAiAdvice.isEmpty() ? "✨ 生成我的专属分身建议" : "↻ 重新生成分身建议"),
                UiKit.ACCENT_BRAND, 0xFF6366F1);
        btnAi.setEnabled(!aiLoading);
        btnAi.setOnClickListener(v -> {
            aiLoading = true;
            renderContent();
            final List<TwinEngineClient.AppEntry> copy = new ArrayList<>(snapshot.installableApps);
            bgPool.submit(() -> {
                final String plan = TwinEngineClient.generateAISpacePlan(copy);
                runOnUiThread(() -> {
                    cachedAiAdvice = plan;
                    aiLoading = false;
                    renderContent();
                });
            });
        });
        aiCard.addView(btnAi);
        contentContainer.addView(aiCard);

        // 2. Clean, Reassuring User Guide Cards
        addFaqCard(
                "双开微信、小红书安全吗？会不会封号？",
                "完全安全。双影空间直接使用 Android 16 系统自带的多用户空间机制，不修改安装包签名、不注入任何外挂脚本，与官方原版应用拥有完全一致的安全等级。"
        );
        addFaqCard(
                "「应用双开」「工作空间」「隐私空间」怎么选？",
                "• 日常微信小号、副卡社交选「应用双开」，可直接发送主相册照片；\n"
                + "• 企业微信、飞书钉钉选「工作空间」，下班后点一下免打扰即可彻底关闭后台消息；\n"
                + "• 个人私密应用选「隐私空间」，上锁后桌面和通知栏完全不留痕迹。"
        );
        addFaqCard(
                "卸载分身会影响我原来的主账号聊天记录吗？",
                "绝不会。每个分身的数据存放在系统独立隔离目录中，卸载分身只会清理该分身自身的数据，主空间原有的应用和聊天记录 100% 完好无损。"
        );
    }

    private void addFaqCard(String question, String answer) {
        LinearLayout card = makeCard(UiKit.BG_CARD, UiKit.STROKE_SUBTLE);
        TextView q = new TextView(this);
        q.setText(question);
        q.setTextColor(UiKit.TEXT_PRIMARY);
        q.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        q.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(q);

        TextView a = new TextView(this);
        a.setText(answer);
        a.setTextColor(UiKit.TEXT_SECONDARY);
        a.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        a.setLineSpacing(dp(2.5f), 1.05f);
        a.setPadding(0, dp(6), 0, 0);
        card.addView(a);
        contentContainer.addView(card);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PROVISION_MANAGED) {
            if (resultCode == RESULT_OK) {
                Toast.makeText(this, "独立分身引擎已永久激活，正在初始化空间...", Toast.LENGTH_SHORT).show();
                contentContainer.postDelayed(() -> refreshAll(false), 900);
            } else {
                pendingStandaloneCloneApp = null;
                contentContainer.postDelayed(() -> {
                    refreshAll(false);
                    if (StandaloneProfileEngine.hasSecondaryProfile(this) && !StandaloneProfileEngine.isStandaloneReady(this)) {
                        promptRepairStuckProfile();
                    } else {
                        Toast.makeText(this, "未完成独立空间激活（已取消或系统已存在工作资料）", Toast.LENGTH_LONG).show();
                    }
                }, 400);
            }
        } else if (requestCode == REQ_STANDALONE_OP) {
            String msg = data != null ? data.getStringExtra(StandaloneProfileEngine.EXTRA_RESULT_MSG) : null;
            if (msg != null && !msg.isEmpty()) {
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
            } else if (resultCode == RESULT_OK) {
                Toast.makeText(this, "独立分身操作已完成", Toast.LENGTH_SHORT).show();
            }
            refreshAll(false);
        }
    }

    private void promptRepairStuckProfile() {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("修复独立分身空间")
                .setMessage("检测到本机已存在一个未完成初始化的工作资料空间（可能是旧版本中断或系统限制导致）。\n\n"
                        + "• 方式 1：点击「尝试自动修复」立即唤醒并完成初始化；\n"
                        + "• 方式 2：若该工作资料被系统锁定为禁用状态，点击「前往系统设置」找到「工作资料 / 账号」将其移除，随后返回双影空间即可 3 秒重新激活。")
                .setPositiveButton("尝试自动修复", (d, w) -> {
                    boolean launched = StandaloneProfileEngine.tryRepairStuckProfile(this);
                    if (launched) {
                        Toast.makeText(this, "已唤醒工作空间，正在完成自动初始化...", Toast.LENGTH_SHORT).show();
                        contentContainer.postDelayed(() -> refreshAll(false), 1200);
                    } else {
                        Toast.makeText(this, "该残留工作资料处于系统禁用状态，请在设置中移除后重新激活", Toast.LENGTH_LONG).show();
                        StandaloneProfileEngine.openWorkProfileRemovalSettings(this);
                    }
                })
                .setNeutralButton("前往系统设置", (d, w) -> StandaloneProfileEngine.openWorkProfileRemovalSettings(this))
                .setNegativeButton("取消", null)
                .show();
    }

    private void promptActivateStandaloneEngine(final TwinEngineClient.AppEntry appAfterActivate) {
        if (snapshot != null && snapshot.hasUnreadyProfile) {
            promptRepairStuckProfile();
            return;
        }
        if (!StandaloneProfileEngine.canProvisionManagedProfile(this)) {
            Toast.makeText(this, "当前系统不支持独立工作空间配置", Toast.LENGTH_LONG).show();
            return;
        }
        String appHint = appAfterActivate != null
                ? ("激活后将自动为您离线创建「" + appAfterActivate.label + "」独立分身。\n\n")
                : "";
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("一键激活独立分身引擎")
                .setMessage(appHint
                        + "• 完全脱离电脑、无需 Wi-Fi、无需 ADB、无需 Root\n"
                        + "• 基于 Android 16 原生隔离空间，重启手机永久有效\n"
                        + "• 点击「立即激活」并在系统界面同意创建即可（约 3 秒）")
                .setPositiveButton("立即激活", (d, w) -> {
                    pendingStandaloneCloneApp = appAfterActivate;
                    try {
                        startActivityForResult(StandaloneProfileEngine.buildProvisionIntent(this), REQ_PROVISION_MANAGED);
                    } catch (Throwable t) {
                        pendingStandaloneCloneApp = null;
                        Toast.makeText(this, "拉起系统激活页失败: " + t.getMessage(), Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("暂不", null)
                .show();
    }

    // =========================================================================
    // Backend Operations
    // =========================================================================
    private void purgeSystemClonesNow() {
        if (!snapshot.helperOnline) {
            if (snapshot.standaloneProfileReady) {
                StandaloneProfileEngine.dispatchPurgeSystem(this, REQ_STANDALONE_OP);
            } else {
                Toast.makeText(this, "独立分身引擎尚未激活，系统分身残留为 0", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        bgPool.submit(() -> {
            try {
                JSONObject res = TwinEngineClient.purgeSystemClones();
                final int count = res != null ? res.optInt("removedCount", 0) : 0;
                runOnUiThread(() -> {
                    Toast.makeText(MainActivity.this,
                            count > 0 ? "已清理 " + count + " 个多余系统分身图标"
                                      : "巡检通过：三大分身空间纯净无系统应用残留",
                            Toast.LENGTH_SHORT).show();
                    refreshAll(false);
                });
            } catch (Throwable t) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "巡检异常: " + t.getMessage(), Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void ensureSingleSpace(final String spaceKey) {
        if (!snapshot.helperOnline) {
            if (!snapshot.standaloneProfileReady) {
                promptActivateStandaloneEngine(null);
            } else {
                Toast.makeText(this, "独立分身空间已就绪，可直接前往「添加分身」离线多开应用", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        bgPool.submit(() -> {
            try {
                JSONObject r = TwinEngineClient.ensureSpace(spaceKey);
                final boolean ok = r != null && r.optBoolean("ok", false);
                runOnUiThread(() -> {
                    Toast.makeText(MainActivity.this, ok ? "空间已成功启用" : "启用空间失败", Toast.LENGTH_SHORT).show();
                    refreshAll(false);
                });
            } catch (Throwable t) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "错误: " + t.getMessage(), Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void toggleSpaceRunning(final TwinEngineClient.SpaceStatus sp) {
        final boolean targetRunning = !sp.running;
        if (sp.exists && sp.userId > 0) {
            // Always update Android native Quiet Mode first so Work / Private profiles unfreeze cleanly
            StandaloneProfileEngine.setProfileQuietMode(getApplicationContext(), sp.userId, !targetRunning);
        }
        if (!snapshot.helperOnline) {
            if (sp.exists && sp.userId > 0) {
                Toast.makeText(this,
                        targetRunning ? "已唤醒「" + sp.title + "」" : "「" + sp.title + "」已开启休眠锁定",
                        Toast.LENGTH_SHORT).show();
                contentContainer.postDelayed(() -> refreshAll(false), 700);
            } else {
                promptActivateStandaloneEngine(null);
            }
            return;
        }
        bgPool.submit(() -> {
            try {
                TwinEngineClient.setSpaceRunning(sp.userId, targetRunning);
                if (!targetRunning && "private".equals(sp.spaceKey)) {
                    vaultUnlockedInSession = false;
                }
                runOnUiThread(() -> {
                    Toast.makeText(MainActivity.this,
                            targetRunning ? "已唤醒「" + sp.title + "」" : "「" + sp.title + "」已开启休眠锁定",
                            Toast.LENGTH_SHORT).show();
                    refreshAll(false);
                });
            } catch (Throwable t) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "操作失败: " + t.getMessage(), Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void performCloneApp(final int userId, final String spaceKey, final TwinEngineClient.AppEntry app) {
        if (snapshot != null && snapshot.oemCrossUserPkgBug
                && TwinEngineClient.PKG_WHATSAPP.equals(app.packageName)) {
            handleWhatsappSafeDualOpen(app);
            return;
        }
        Toast.makeText(this, "正在开启「" + app.label + "」分身...", Toast.LENGTH_SHORT).show();
        bgPool.submit(() -> {
            boolean helperReady = snapshot != null && snapshot.helperOnline;
            if (!helperReady) {
                helperReady = OnDeviceHelperBootstrapper.ensureHelperRunning(getApplicationContext(), "clone_tap", 3500);
            }
            if (!helperReady) {
                runOnUiThread(() -> {
                    if (snapshot != null && snapshot.standaloneProfileReady) {
                        boolean dispatched = StandaloneProfileEngine.dispatchCloneApp(
                                MainActivity.this, app.packageName, app.label, REQ_STANDALONE_OP);
                        if (!dispatched) {
                            Toast.makeText(MainActivity.this, "无法启动独立分身安装器，请重新激活独立引擎", Toast.LENGTH_LONG).show();
                        }
                    } else {
                        promptActivateStandaloneEngine(app);
                    }
                });
                return;
            }
            try {
                JSONObject res = TwinEngineClient.cloneApp(userId, spaceKey, app.packageName);
                final boolean ok = res != null && res.optBoolean("ok", false);
                final String errMsg = res != null ? res.optString("error", res.optString("output")) : "";
                if (!ok && "managed".equals(spaceKey) && snapshot != null && snapshot.standaloneProfileReady) {
                    runOnUiThread(() -> StandaloneProfileEngine.dispatchCloneApp(
                            MainActivity.this, app.packageName, app.label, REQ_STANDALONE_OP));
                    return;
                }
                runOnUiThread(() -> {
                    if (ok) {
                        Toast.makeText(MainActivity.this,
                                "已成功开启「" + app.label + "」分身，点击打开即可登录", Toast.LENGTH_SHORT).show();
                        refreshAll(false);
                    } else {
                        Toast.makeText(MainActivity.this, "开启失败: " + errMsg, Toast.LENGTH_LONG).show();
                    }
                });
            } catch (Throwable t) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "开启异常: " + t.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private void performQuadClone(final TwinEngineClient.AppEntry app) {
        if (snapshot != null && snapshot.oemCrossUserPkgBug
                && TwinEngineClient.PKG_WHATSAPP.equals(app.packageName)) {
            handleWhatsappSafeDualOpen(app);
            return;
        }
        if (!snapshot.helperOnline) {
            performCloneApp(-1, "managed", app);
            return;
        }
        Toast.makeText(this, "正在为「" + app.label + "」开启三大分身空间...", Toast.LENGTH_SHORT).show();
        bgPool.submit(() -> {
            try {
                TwinEngineClient.cloneApp(snapshot.cloneSpace.userId, "clone", app.packageName);
                TwinEngineClient.cloneApp(snapshot.managedSpace.userId, "managed", app.packageName);
                TwinEngineClient.cloneApp(snapshot.privateSpace.userId, "private", app.packageName);
                runOnUiThread(() -> {
                    Toast.makeText(MainActivity.this,
                            "「" + app.label + "」已在三大分身空间全部就绪", Toast.LENGTH_SHORT).show();
                    spaceFilter = "all";
                    switchTab(TAB_MY_CLONES);
                    refreshAll(false);
                });
            } catch (Throwable t) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "操作异常: " + t.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private void launchInstance(final TwinEngineClient.ClonedInstance ci, final boolean dual) {
        bgPool.submit(() -> {
            final boolean ok = TwinEngineClient.launchClonedApp(MainActivity.this, ci.userId, ci.packageName, dual);
            runOnUiThread(() -> {
                if (ok) {
                    Toast.makeText(MainActivity.this,
                            dual ? "正在同屏唤醒主应用与「" + ci.label + "」分身"
                                 : "正在打开「" + ci.label + "」(" + ci.shortTag + ")",
                            Toast.LENGTH_SHORT).show();
                    contentContainer.postDelayed(() -> refreshAll(false), 900);
                } else {
                    Toast.makeText(MainActivity.this, "打开失败，请确认所在空间未被锁定", Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private void stopCloneProcess(final TwinEngineClient.ClonedInstance ci) {
        bgPool.submit(() -> {
            try {
                TwinEngineClient.forceStopClone(ci.userId, ci.packageName);
                runOnUiThread(() -> {
                    Toast.makeText(MainActivity.this, "已结束「" + ci.label + "」分身后台进程", Toast.LENGTH_SHORT).show();
                    refreshAll(false);
                });
            } catch (Throwable ignored) {
            }
        });
    }

    private void handleWhatsappSafeDualOpen(final TwinEngineClient.AppEntry app) {
        if (TwinEngineClient.isPackageInstalledInUser0(this, TwinEngineClient.PKG_WHATSAPP_COMPANION)) {
            TwinEngineClient.setWhatsappCompanionDetached(this, false);
            Toast.makeText(this, "已启用 WhatsApp 官方独立双开舱（零封号 · 免跨用户权限限制）", Toast.LENGTH_SHORT).show();
            spaceFilter = "all";
            switchTab(TAB_MY_CLONES);
            refreshAll(false);
            return;
        }
        showWhatsappSafeDualOpenSheet(app);
    }

    private void showWhatsappSafeDualOpenSheet(final TwinEngineClient.AppEntry app) {
        final boolean companionInstalled = TwinEngineClient.isPackageInstalledInUser0(
                this, TwinEngineClient.PKG_WHATSAPP_COMPANION);
        final UiKit.SheetHandle sh = UiKit.createBottomSheet(this);
        LinearLayout body = sh.body;

        TextView title = new TextView(this);
        title.setText("WhatsApp 官方零封号双开引擎");
        title.setTextColor(UiKit.TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        body.addView(title);

        TextView desc = new TextView(this);
        desc.setText("检测到当前系统固件在副用户空间（User 10/11/12）调用 PackageManager.getInstalledPackages(0) 存在跨用户权限拦截，直接镜像克隆会导致 WhatsApp 注册报错「无法连接，请稍后重试」，且修改 APK 签名会触发官方封号。\n\n双影空间为您提供两种在主空间（User 0）100% 稳定运行、官方原版签名的安全双开方案：");
        desc.setTextColor(UiKit.TEXT_SECONDARY);
        desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        desc.setLineSpacing(dp(2.5f), 1.05f);
        desc.setPadding(0, dp(6), 0, dp(14));
        body.addView(desc);

        if (companionInstalled) {
            addSheetActionRow(body,
                    "🚀  立即打开 WhatsApp 官方独立双开舱",
                    "本机已就绪官方并行版（支持普通个人手机号直接登录，独立图标与通知）",
                    0xFF34D399,
                    v -> {
                        sh.dialog.dismiss();
                        TwinEngineClient.setWhatsappCompanionDetached(MainActivity.this, false);
                        TwinEngineClient.launchClonedApp(MainActivity.this, 0, TwinEngineClient.PKG_WHATSAPP_COMPANION, false);
                        switchTab(TAB_MY_CLONES);
                        refreshAll(false);
                    });
        } else {
            addSheetActionRow(body,
                    "🚀  安装/启用 WhatsApp 官方独立双开版（推荐）",
                    "Meta 官方并行包（无需营业执照，普通个人手机号直接注册聊天，100% 零封号）",
                    0xFF34D399,
                    v -> {
                        sh.dialog.dismiss();
                        TwinEngineClient.setWhatsappCompanionDetached(MainActivity.this, false);
                        openWhatsappCompanionStore();
                    });
        }

        addSheetActionRow(body,
                "👥  使用主 WhatsApp 内置「双号同登」",
                "打开主 WhatsApp → 右上角 ⋮ → 设置 → 账号 → 添加账号（单应用双号同时在线）",
                0xFF93C5FD,
                v -> {
                    sh.dialog.dismiss();
                    TwinEngineClient.launchClonedApp(MainActivity.this, 0, TwinEngineClient.PKG_WHATSAPP, false);
                    Toast.makeText(MainActivity.this, "进入 WhatsApp 后点击：右上角 ⋮ → 设置 → 账号 → 添加账号", Toast.LENGTH_LONG).show();
                });

        sh.dialog.show();
    }

    private void openWhatsappCompanionStore() {
        try {
            Intent market = new Intent(Intent.ACTION_VIEW,
                    Uri.parse("market://details?id=" + TwinEngineClient.PKG_WHATSAPP_COMPANION));
            market.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(market);
            return;
        } catch (Throwable ignored) {
        }
        try {
            Intent web = new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://play.google.com/store/apps/details?id=" + TwinEngineClient.PKG_WHATSAPP_COMPANION));
            web.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(web);
        } catch (Throwable t) {
            Toast.makeText(this, "请前往应用商店搜索安装 WhatsApp Business", Toast.LENGTH_LONG).show();
        }
    }

    private void confirmRemoveClone(final TwinEngineClient.ClonedInstance ci) {
        if (ci.isOfficialCompanion) {
            new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("管理 WhatsApp 官方双开舱")
                    .setMessage("您可以将「WhatsApp 官方双开舱」仅从双影空间列表中隐藏（保留应用与聊天记录），或彻底卸载该双开应用（主 WhatsApp 账号 100% 不受影响）。")
                    .setNeutralButton("仅移出列表", (d, w) -> {
                        TwinEngineClient.setWhatsappCompanionDetached(MainActivity.this, true);
                        Toast.makeText(MainActivity.this, "已从双影列表隐藏（在添加分身中可随时一键恢复）", Toast.LENGTH_SHORT).show();
                        refreshAll(false);
                    })
                    .setPositiveButton("卸载双开应用", (d, w) -> {
                        try {
                            Intent del = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + ci.packageName));
                            startActivity(del);
                        } catch (Throwable t) {
                            Toast.makeText(MainActivity.this, "无法拉起系统卸载界面: " + t.getMessage(), Toast.LENGTH_SHORT).show();
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("卸载分身确认")
                .setMessage("确定要卸载「" + ci.label + " · " + ci.spaceTag + "」吗？\n\n仅清理该分身内的账号数据，手机原有的主应用及聊天记录 100% 不受任何影响。")
                .setPositiveButton("确认卸载", (d, w) -> {
                    if (!snapshot.helperOnline && snapshot.standaloneProfileReady) {
                        StandaloneProfileEngine.dispatchRemoveClone(MainActivity.this, ci.packageName, ci.label, REQ_STANDALONE_OP);
                        return;
                    }
                    bgPool.submit(() -> {
                        try {
                            TwinEngineClient.removeClone(ci.userId, ci.packageName);
                            runOnUiThread(() -> {
                                Toast.makeText(MainActivity.this, "已卸载「" + ci.label + "」分身", Toast.LENGTH_SHORT).show();
                                refreshAll(false);
                            });
                        } catch (Throwable t) {
                            runOnUiThread(() -> Toast.makeText(MainActivity.this, "卸载失败: " + t.getMessage(), Toast.LENGTH_SHORT).show());
                        }
                    });
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showConfigureVaultPinDialog() {
        final SharedPreferences sp = getSharedPreferences(ProxyLaunchActivity.PREFS_SECURITY, Context.MODE_PRIVATE);
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        input.setHint("输入 4~8 位数字密码（留空则关闭密码）");

        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("设置隐私空间密码")
                .setView(input)
                .setPositiveButton("保存", (d, w) -> {
                    String pin = input.getText() != null ? input.getText().toString().trim() : "";
                    sp.edit().putString(ProxyLaunchActivity.KEY_VAULT_PIN, pin).apply();
                    vaultUnlockedInSession = pin.isEmpty();
                    Toast.makeText(MainActivity.this,
                            pin.isEmpty() ? "已关闭隐私密码保护" : "隐私空间密码已生效",
                            Toast.LENGTH_SHORT).show();
                    renderContent();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void promptUnlockVaultSession(final String expectedPin) {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        input.setHint("请输入数字密码");

        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("解锁隐私空间")
                .setView(input)
                .setPositiveButton("解锁", (d, w) -> {
                    String entered = input.getText() != null ? input.getText().toString().trim() : "";
                    if (expectedPin.equals(entered)) {
                        vaultUnlockedInSession = true;
                        renderContent();
                    } else {
                        Toast.makeText(MainActivity.this, "密码不正确", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // =========================================================================
    // UI Helpers
    // =========================================================================
    private LinearLayout makeCard(int fillArgb, int strokeArgb) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(UiKit.shape(fillArgb, strokeArgb, dp(1), dp(18)));
        box.setPadding(dp(16), dp(15), dp(16), dp(15));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(11);
        box.setLayoutParams(lp);
        return box;
    }

    private TextView makePrimaryButton(String text, int startColor, int endColor) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(22), dp(11.5f), dp(22), dp(11.5f));
        tv.setBackground(UiKit.rippleGradient(startColor, endColor, dp(14)));
        return tv;
    }

    private int dp(float v) {
        return UiKit.dp(this, v);
    }
}
