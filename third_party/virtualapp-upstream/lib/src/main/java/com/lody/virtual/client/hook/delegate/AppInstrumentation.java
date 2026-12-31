package com.lody.virtual.client.hook.delegate;

import android.app.Activity;
import android.app.Application;
import android.app.Fragment;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.RemoteException;
import android.os.UserHandle;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.webkit.WebView;
import android.webkit.WebSettings;

import com.lody.virtual.client.NativeEngine;
import com.lody.virtual.client.VClient;
import com.lody.virtual.client.core.InvocationStubManager;
import com.lody.virtual.client.core.VirtualCore;
import com.lody.virtual.client.fixer.ActivityFixer;
import com.lody.virtual.client.fixer.ContextFixer;
import com.lody.virtual.client.hook.proxies.am.HCallbackStub;
import com.lody.virtual.client.ipc.VActivityManager;
import com.lody.virtual.client.stub.StubManifest;
import com.lody.virtual.client.interfaces.IInjector;
import com.lody.virtual.helper.compat.ActivityManagerCompat;
import com.lody.virtual.helper.compat.BundleCompat;
import com.lody.virtual.helper.compat.LimbusAuthenticationCompat;
import com.lody.virtual.helper.utils.ContainerDiagnosticLog;
import com.lody.virtual.os.VUserHandle;
import com.lody.virtual.remote.ClientConfig;
import com.lody.virtual.remote.StubActivityRecord;
import com.xdja.zs.IUiCallback;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import mirror.android.app.ActivityThread;
import mirror.android.app.LoadedApk;

/**
 * <p>负责在虚拟进程中接管 Android Instrumentation，并在目标 Activity 创建前恢复其包、
 * 主题、调用身份和厂商兼容环境。</p>
 *
 * @author Lody
 */
public final class AppInstrumentation extends InstrumentationDelegate implements IInjector {

    private static final String TAG = AppInstrumentation.class.getSimpleName();
    private static final String LIMBUS_PACKAGE = "com.ProjectMoon.LimbusCompany";
    // compileSdk 35 尚未提供 Android 16 的常量，因此在这里明确保留 API 级别。
    private static final int ANDROID_16_API_LEVEL = 36;
    private static final String GMS_PACKAGE = "com.google.android.gms";
    private static final String MICROG_ASSISTED_SIGN_IN_ACTIVITY =
            "org.microg.gms.auth.signin.AssistedSignInActivity";
    private static final String MICROG_AUTH_SIGN_IN_ACTIVITY =
            "org.microg.gms.auth.signin.AuthSignInActivity";
    private static final String MICROG_LOGIN_ACTIVITY =
            "org.microg.gms.auth.login.LoginActivity";
    private static final String MICROG_CONSENT_SIGN_IN_ACTIVITY =
            "org.microg.gms.auth.consent.ConsentSignInActivity";
    private static Object sActivityClientControllerBase;
    private static Object sActivityClientControllerProxy;
    // 仅缓存系统 token 到父组件的元信息，在 onCreate 前发布，不能依赖 ActivityThread 的实例登记时序。
    // 弱键用于覆盖异常创建后没有 onDestroy 的情况；正常销毁也会显式移除，不保留任何认证参数。
    private static final Map<IBinder, ComponentName> sMicrogSignInCallingActivities =
            Collections.synchronizedMap(new WeakHashMap<IBinder, ComponentName>());
    private static boolean sOplusActivityManagerFallbackAttempted;
    private static final long LIMBUS_PAUSE_STALL_DUMP_DELAY_MS = 1200L;
    private static final long LIMBUS_STALL_DUMP_COOLDOWN_MS = 10000L;
    private static final AtomicLong sLastLimbusStallDumpUptimeMs = new AtomicLong(0L);
    private static final ScheduledExecutorService sLimbusPauseWatchdog =
            Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
                @Override
                public Thread newThread(Runnable runnable) {
                    Thread thread = new Thread(runnable, "LimbusPauseWatchdog");
                    thread.setDaemon(true);
                    return thread;
                }
            });

    private static AppInstrumentation gDefault;
    private final WeakHashMap<Activity, StubActivityRecord> pendingStubRecords = new WeakHashMap<>();

    private AppInstrumentation(Instrumentation base) {
        super(base);
    }

    public static AppInstrumentation getDefault() {
        if (gDefault == null) {
            synchronized (AppInstrumentation.class) {
                if (gDefault == null) {
                    gDefault = create();
                }
            }
        }
        return gDefault;
    }

    private static AppInstrumentation create() {
        Instrumentation instrumentation = ActivityThread.mInstrumentation.get(VirtualCore.mainThread());
        if (instrumentation instanceof AppInstrumentation) {
            return (AppInstrumentation) instrumentation;
        }
        return new AppInstrumentation(instrumentation);
    }


    @Override
    public void inject() {
        base = ActivityThread.mInstrumentation.get(VirtualCore.mainThread());
        Log.i("LimbusVA", "AppInstrumentation inject base=" + base);
        ActivityThread.mInstrumentation.set(VirtualCore.mainThread(), this);
        Log.i("LimbusVA", "AppInstrumentation inject done current="
                + ActivityThread.mInstrumentation.get(VirtualCore.mainThread()));
    }

    @Override
    public boolean isEnvBad() {
        return !checkInstrumentation(ActivityThread.mInstrumentation.get(VirtualCore.mainThread()));
    }

    private boolean checkInstrumentation(Instrumentation instrumentation) {
        if (instrumentation instanceof AppInstrumentation) {
            return true;
        }
        Class<?> clazz = instrumentation.getClass();
        if (Instrumentation.class.equals(clazz)) {
            return false;
        }
        do {
            Field[] fields = clazz.getDeclaredFields();
            if (fields != null) {
                for (Field field : fields) {
                    if (Instrumentation.class.isAssignableFrom(field.getType())) {
                        field.setAccessible(true);
                        Object obj;
                        try {
                            obj = field.get(instrumentation);
                        } catch (IllegalAccessException e) {
                            return false;
                        }
                        if ((obj instanceof AppInstrumentation)) {
                            return true;
                        }
                    }
                }
            }
            clazz = clazz.getSuperclass();
        } while (!Instrumentation.class.equals(clazz));
        return false;
    }

    private void checkActivityCallback() {
        InvocationStubManager.getInstance().checkEnv(HCallbackStub.class);
        InvocationStubManager.getInstance().checkEnv(AppInstrumentation.class);
    }

    /**
     * 在目标 Activity 执行 {@code onCreate()} 前恢复虚拟应用上下文，并应用必要的系统兼容修复。
     *
     * @param activity 即将创建的目标 Activity
     * @param icicle Android 传入的已保存实例状态，可为空
     */
    @Override
    public void callActivityOnCreate(Activity activity, Bundle icicle) {
        checkActivityCallback();
        ActivityInfo targetInfo = applyStubActivityRecord(activity);
        if (targetInfo == null) {
            targetInfo = getVirtualTargetActivityInfo(activity);
        }
        // Android 9+ HCallback may unwrap the host stub before Instrumentation.newActivity(), so
        // pendingStubRecords is empty even though this is still a client-local virtual Activity.
        restoreVirtualCallingIdentity(activity, targetInfo);
        ContextFixer.fixContext(activity);
        restoreTargetActivityContext(activity, targetInfo);
        applyLimbusThreadContextClassLoader(targetInfo, "callActivityOnCreate");
        // ActivityFixer 会首次读取 Theme；必须先创建目标主题，避免缓存宿主 Stub 的非 AppCompat 样式。
        restoreMicrogSignInTheme(activity, targetInfo);
        ActivityFixer.fixActivity(activity);
        // Unity 会在 Activity.onCreate() 内创建 PhoneWindow。必须在进入目标 Activity 之前完成
        // ColorOS 服务兜底，否则厂商导航栏策略会直接解引用尚未创建的服务并终止主线程。
        installOplusActivityManagerFallbackIfNeeded(activity);
        ActivityInfo info = mirror.android.app.Activity.mActivityInfo.get(activity);
        if (info != null) {
            boolean microgThemeRebuilt = LimbusAuthenticationCompat.resolveMicrogSignInTheme(
                    VClient.get().getCurrentPackage(),
                    info.packageName,
                    info.name,
                    info.theme,
                    info.applicationInfo == null ? 0 : info.applicationInfo.theme) != 0;
            if (info.theme != 0 && !microgThemeRebuilt) {
                activity.setTheme(info.theme);
            }
            int targetOrientation = info.screenOrientation;
            if (LIMBUS_PACKAGE.equals(info.packageName)) {
                targetOrientation = LimbusOrientationManager.resolveInitialOrientation(activity, info.screenOrientation);
            }
            boolean shouldApplyOrientation = (activity.getRequestedOrientation() == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    && targetOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
                    || (LIMBUS_PACKAGE.equals(info.packageName) && targetOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
            if (shouldApplyOrientation) {
                if (activity.getRequestedOrientation() != targetOrientation) {
                    ActivityManagerCompat.setActivityOrientation(activity, targetOrientation);
                    boolean needWait;
                    //set orientation
                    Configuration configuration = activity.getResources().getConfiguration();
                    if (isOrientationLandscape(targetOrientation)) {
                        needWait = configuration.orientation != Configuration.ORIENTATION_LANDSCAPE;
                        configuration.orientation = Configuration.ORIENTATION_LANDSCAPE;
                    } else {
                        needWait = configuration.orientation != Configuration.ORIENTATION_PORTRAIT;
                        configuration.orientation = Configuration.ORIENTATION_PORTRAIT;
                    }
                    if (needWait) {
                        try {
                            Thread.sleep(800);
                        } catch (Exception e) {
                            //ignore
                        }
                    }
                }
            }
            if (LIMBUS_PACKAGE.equals(info.packageName)) {
                LimbusOrientationManager.get().attach(activity);
            }
        }
        super.callActivityOnCreate(activity, icicle);
        if (activity != null && LIMBUS_PACKAGE.equals(activity.getPackageName())) {
            LimbusOrientationManager.get().applyLockedOrientation(activity);
        }
        applyMicrogLoginSystemBarInsetsIfNeeded(activity);
        exposeMicrogLoginWebViewIfBridgeStalls(activity);
    }

    /**
     * 在任何样式读取和目标生命周期之前，为精确的两层 microG 登录页新建目标主题。
     *
     * <p>仅调用 setTheme() 会复用已创建的宿主 Theme，且 ActivityInfo.theme 为零时不会
     * 自动继承目标应用主题。这里使用目标 Resources 新建 Theme，防止 AppCompat 在
     * onPostCreate() 读取不到必需属性后终止整个 GMS UI 进程。</p>
     *
     * @param activity 即将执行 onCreate 的目标页面
     * @param targetInfo 最终虚拟 Activity 信息，可为空
     */
    private void restoreMicrogSignInTheme(Activity activity, ActivityInfo targetInfo) {
        if (targetInfo == null) {
            return;
        }
        int themeId = LimbusAuthenticationCompat.resolveMicrogSignInTheme(
                VClient.get().getCurrentPackage(), targetInfo.packageName, targetInfo.name,
                targetInfo.theme,
                targetInfo.applicationInfo == null ? 0 : targetInfo.applicationInfo.theme);
        if (themeId == 0) {
            return;
        }
        try {
            Resources resources = getTargetActivityResources(activity, targetInfo);
            Resources.Theme targetTheme = resources.newTheme();
            targetTheme.applyStyle(themeId, true);
            // setTheme(Theme) 直接替换整个 Theme；不能把目标样式叠加到宿主已缓存的主题上。
            activity.setTheme(targetTheme);
            if (mirror.android.view.ContextThemeWrapper.mThemeResource != null) {
                mirror.android.view.ContextThemeWrapper.mThemeResource.set(activity, themeId);
            }
            Log.i("LimbusVA", "Rebuilt microG sign-in target theme activity="
                    + targetInfo.name + " theme=" + themeId);
        } catch (Throwable error) {
            Log.e("LimbusVA", "Unable to rebuild microG sign-in target theme activity="
                    + targetInfo.name, error);
        }
    }

    /**
     * 为容器内 microG {@code LoginActivity} 补齐 Android 15+ 强制 Edge-to-Edge 下的系统栏与输入法避让，
     * 并确保窗口具备不透明白底。
     *
     * <p>microG 的 {@code login_assistant} 布局未声明 {@code fitsSystemWindows}，在宿主以
     * {@code targetSdk = 35} 运行时，底部 54dp 的“返回/登录”按钮栏会落入系统三键导航栏或手势条背后
     * 导致点击被系统吞掉；同时明确亮色背景可防止残留透明窗口在异常态下显黑。</p>
     */
    private void applyMicrogLoginSystemBarInsetsIfNeeded(Activity activity) {
        if (activity == null) {
            return;
        }
        if (!LimbusAuthenticationCompat.shouldApplyMicrogLoginSystemBarInsets(
                VClient.get().getCurrentPackage(),
                activity.getPackageName(),
                activity.getClass().getName())) {
            return;
        }
        try {
            Window window = activity.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(Color.WHITE));
            }
        } catch (Throwable error) {
            Log.w("LimbusVA", "Unable to set opaque background for microG LoginActivity", error);
        }
        if (Build.VERSION.SDK_INT < 35) {
            return;
        }
        try {
            View content = activity.findViewById(android.R.id.content);
            if (content == null) {
                return;
            }
            View target = (content instanceof ViewGroup && ((ViewGroup) content).getChildCount() > 0)
                    ? ((ViewGroup) content).getChildAt(0)
                    : content;
            final int initLeft = target.getPaddingLeft();
            final int initTop = target.getPaddingTop();
            final int initRight = target.getPaddingRight();
            final int initBottom = target.getPaddingBottom();
            target.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars()
                                | WindowInsets.Type.displayCutout()
                                | WindowInsets.Type.ime()
                );
                view.setPadding(
                        initLeft + bars.left,
                        initTop + bars.top,
                        initRight + bars.right,
                        initBottom + bars.bottom
                );
                return insets;
            });
            target.requestApplyInsets();
            Log.i("LimbusVA", "Applied Android 15+ system bar insets for microG LoginActivity");
        } catch (Throwable error) {
            Log.w("LimbusVA", "Unable to apply system bar insets for microG LoginActivity", error);
        }
    }

    private void exposeMicrogLoginWebViewIfBridgeStalls(Activity activity) {
        if (activity == null
                || !GMS_PACKAGE.equals(VClient.get().getCurrentPackage())
                || !MICROG_LOGIN_ACTIVITY.equals(activity.getClass().getName())) {
            return;
        }
        monitorMicrogLoginNavigation(activity, null, 180);
    }

    // 部分机型直到用户确认登录才创建或替换 WebView。空白页必须保持隐藏，否则会挡住确认按钮。
    private void monitorMicrogLoginNavigation(Activity activity, WebView prepared, int remainingChecks) {
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        View decor = activity.getWindow().getDecorView();
        WebView current = findDescendantWebView(activity.findViewById(android.R.id.content));
        boolean navigating = current != null && isGoogleLoginPage(current);
        if (current != null && current != prepared && !navigating) {
            prepareMicrogNetwork(current.getSettings());
        }
        if (navigating && current.isAttachedToWindow()) {
            decor.postDelayed(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) {
                    return;
                }
                if (current.isAttachedToWindow() && isGoogleLoginPage(current)) {
                    recoverMicrogLoginWebViewIfNeeded(current);
                } else if (remainingChecks > 0) {
                    monitorMicrogLoginNavigation(activity, current, remainingChecks - 1);
                }
            }, 3000L);
        } else if (remainingChecks > 0) {
            decor.postDelayed(() -> monitorMicrogLoginNavigation(activity, current, remainingChecks - 1), 1000L);
        } else {
            ContainerDiagnosticLog.warn("LimbusVA", "Google login navigation timeout webView=" + (current != null));
        }
    }

    private boolean isGoogleLoginPage(WebView view) {
        String url = view.getUrl();
        return url != null && url.startsWith("https://accounts.google.com/");
    }

    private void prepareMicrogNetwork(WebSettings settings) {
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        if (settings.getBlockNetworkLoads()) {
            try {
                settings.setBlockNetworkLoads(false);
            } catch (SecurityException error) {
                ContainerDiagnosticLog.warn("LimbusVA", "Google login WebView network unavailable");
            }
        }
    }

    private void recoverMicrogLoginWebViewIfNeeded(WebView view) {
        WebSettings settings = view.getSettings();
        boolean offline = settings.getCacheMode() == WebSettings.LOAD_CACHE_ONLY || settings.getBlockNetworkLoads();
        if (offline) {
            prepareMicrogNetwork(settings);
        }
        boolean hidden = view.getVisibility() != View.VISIBLE;
        if (hidden) {
            view.setBackgroundColor(Color.WHITE);
            view.setVisibility(View.VISIBLE);
            view.requestLayout();
            view.invalidate();
            // 页面加载慢时只恢复显示，避免重新请求正在进行的授权。
            if (offline && !settings.getBlockNetworkLoads()) {
                view.reload();
            }
        }
        ContainerDiagnosticLog.info("LimbusVA", "Google login WebView hidden=" + hidden + " offline=" + offline);
    }

    /**
     * 从 Activity 内容树中递归查找 microG 创建的登录 WebView。
     *
     * @param view 当前检查的视图节点
     * @return 找到的首个 WebView；视图树中不存在时返回 {@code null}
     */
    private WebView findDescendantWebView(View view) {
        if (view instanceof WebView) {
            return (WebView) view;
        }
        if (!(view instanceof ViewGroup)) {
            return null;
        }
        ViewGroup group = (ViewGroup) view;
        for (int index = 0; index < group.getChildCount(); index++) {
            WebView childWebView = findDescendantWebView(group.getChildAt(index));
            if (childWebView != null) {
                return childWebView;
            }
        }
        return null;
    }

    /**
     * 为 Android 16 ColorOS 上无法从虚拟进程创建的 Oplus ActivityManager 服务安装无操作实现。
     *
     * <p>ColorOS 的 {@code isAppInDarkModeDataEntity()} 没有检查服务是否为空。VirtualApp 的
     * ActivityManager 代理不实现厂商扩展事务，因此其私有 Singleton 会返回空值。这里复用厂商
     * AIDL 随框架提供的 Default 实现，使只读的窗口外观查询返回安全默认值。除 Limbus
     * 目标进程外，Google 登录的 PendingIntent 桥接 Activity 运行在容器引擎进程，后者没有
     * 当前虚拟包身份；因此也必须按 Activity 类型识别该桥接场景，否则创建登录窗口时仍会
     * 在 {@code PhoneWindow.installDecor()} 中崩溃。桥接页随后启动的虚拟 GMS 身份选择页
     * 位于另一个槽位进程，也没有可用的厂商扩展服务，因此仅对两个明确的 Google 登录
     * Activity 应用相同兜底。</p>
     *
     * @param activity 即将进入 {@code onCreate()} 的 Activity，用于识别容器登录桥接页面
     */
    public static synchronized void installOplusActivityManagerFallbackIfNeeded(Activity activity) {
        String currentPackage = VClient.get().getCurrentPackage();
        String activityClassName = activity == null ? null : activity.getClass().getName();
        if (sOplusActivityManagerFallbackAttempted
                || !LimbusAuthenticationCompat.shouldInstallOplusActivityManagerFallback(
                Build.VERSION.SDK_INT, currentPackage, activityClassName)) {
            return;
        }
        sOplusActivityManagerFallbackAttempted = true;

        try {
            Class<?> managerClass = Class.forName("android.app.OplusActivityManager");
            Field singletonField = managerClass.getDeclaredField("IOplusActivityManagerSingleton");
            singletonField.setAccessible(true);
            Object singleton = singletonField.get(null);
            if (singleton == null || mirror.android.util.Singleton.mInstance == null) {
                Log.w("LimbusVA", "ColorOS ActivityManager singleton is unavailable; skip fallback");
                return;
            }

            Object currentService = mirror.android.util.Singleton.mInstance.get(singleton);
            if (currentService != null) {
                // 真正的厂商服务可用时保持原状，避免覆盖正常 binder 能力。
                return;
            }

            Class<?> defaultClass = Class.forName("android.app.IOplusActivityManager$Default");
            Object fallbackService = defaultClass.getDeclaredConstructor().newInstance();
            mirror.android.util.Singleton.mInstance.set(singleton, fallbackService);
            Log.i("LimbusVA", "Installed Android 16 ColorOS ActivityManager fallback");
        } catch (Throwable error) {
            // 不依赖容易被虚拟系统属性干扰的 ROM 标识；非 ColorOS 没有厂商类，会安全进入这里。
            Log.w("LimbusVA", "Unable to install ColorOS ActivityManager fallback", error);
        }
    }

    private ActivityInfo applyStubActivityRecord(Activity activity) {
        StubActivityRecord record = pendingStubRecords.remove(activity);
        if (record == null || record.intent == null || record.info == null) {
            return null;
        }
        try {
            activity.setIntent(record.intent);
            mirror.android.app.Activity.mActivityInfo.set(activity, record.info);
            IBinder token = mirror.android.app.Activity.mToken.get(activity);
            HCallbackStub.registerActivityTokenIfNeeded(token, record, activity.getTaskId());
        } catch (Throwable error) {
            Log.e("LimbusVA", "AppInstrumentation failed to apply target activity info name="
                    + record.info.name, error);
        }
        return record.info;
    }

    private void restoreVirtualCallingIdentity(Activity activity, ActivityInfo info) {
        if (info == null || info.packageName == null || info.name == null) {
            return;
        }
        ComponentName callingActivity = null;
        String callingPackage = null;
        String callingActivityClass = LimbusAuthenticationCompat.resolveMicrogSignInCallingActivity(
                VClient.get().getCurrentPackage(), info.packageName, info.name);
        if (callingActivityClass != null) {
            // 新增的 LoginActivity 只在精确同进程桥接中恢复父身份；旧的跨进程 VAMS 路径保持原状。
            if ((MICROG_LOGIN_ACTIVITY.equals(info.name) || MICROG_CONSENT_SIGN_IN_ACTIVITY.equals(info.name)
                    || (info.name != null && info.name.startsWith("org.microg.gms.auth.consent.")))
                    && !HCallbackStub.isClientLocalActivityToken(mirror.android.app.Activity.mToken.get(activity))) {
                return;
            }
            callingPackage = GMS_PACKAGE;
            callingActivity = new ComponentName(GMS_PACKAGE, callingActivityClass);
            IBinder token = mirror.android.app.Activity.mToken.get(activity);
            if (token != null) {
                sMicrogSignInCallingActivities.put(token, callingActivity);
            }
            installActivityClientCallerProxyIfNeeded();
        }
        if (callingPackage == null || callingActivity == null) {
            return;
        }
        try {
            if (mirror.android.app.Activity.mCallingPackage != null) {
                mirror.android.app.Activity.mCallingPackage.set(activity, callingPackage);
            }
            if (mirror.android.app.Activity.mCallingActivity != null) {
                mirror.android.app.Activity.mCallingActivity.set(activity, callingActivity);
            }
        } catch (Throwable error) {
            Log.w("LimbusVA", "Unable to restore virtual calling identity activity="
                    + info.packageName + "/" + info.name, error);
        }
    }

    private static synchronized void installActivityClientCallerProxyIfNeeded() {
        if (sActivityClientControllerProxy != null) {
            return;
        }
        try {
            Class<?> activityClientClass = Class.forName("android.app.ActivityClient");
            Class<?> controllerInterface = Class.forName("android.app.IActivityClientController");
            Method getController = activityClientClass.getDeclaredMethod("getActivityClientController");
            getController.setAccessible(true);
            Object base = getController.invoke(null);
            if (base == null || base == sActivityClientControllerProxy) {
                sActivityClientControllerBase = base;
                sActivityClientControllerProxy = base;
                return;
            }
            sActivityClientControllerBase = base;
            InvocationHandler handler = (proxy, method, args) -> {
                String name = method.getName();
                if (args != null && args.length > 0 && args[0] instanceof IBinder
                        && HCallbackStub.isClientLocalActivityToken((IBinder) args[0])) {
                    if ("getCallingPackage".equals(name) || "getCallingActivity".equals(name)) {
                        // onCreate 前已按具体组件登记父身份；不查询尚可能未发布的 ActivityThread 实例。
                        ComponentName caller = sMicrogSignInCallingActivities.get((IBinder) args[0]);
                        if (caller != null) {
                            return "getCallingPackage".equals(name) ? caller.getPackageName() : caller;
                        }
                    }
                }
                return method.invoke(sActivityClientControllerBase, args);
            };
            Object proxy = Proxy.newProxyInstance(
                    controllerInterface.getClassLoader(),
                    new Class<?>[]{controllerInterface},
                    handler);
            Method setController = activityClientClass.getDeclaredMethod(
                    "setActivityClientController",
                    controllerInterface);
            setController.setAccessible(true);
            setController.invoke(null, proxy);
            sActivityClientControllerProxy = proxy;
            Log.i("LimbusVA", "Installed ActivityClient caller proxy for microG sign-in");
        } catch (Throwable error) {
            Log.w("LimbusVA", "Unable to install ActivityClient caller proxy", error);
        }
    }

    private ActivityInfo getVirtualTargetActivityInfo(Activity activity) {
        ActivityInfo info = mirror.android.app.Activity.mActivityInfo.get(activity);
        if (info == null || info.packageName == null) {
            return null;
        }
        if (VirtualCore.get().getHostPkg().equals(info.packageName)) {
            return null;
        }
        if (VirtualCore.get().getInstalledAppInfo(info.packageName, 0) == null) {
            return null;
        }
        return info;
    }

    private void restoreTargetActivityContext(Activity activity, ActivityInfo targetInfo) {
        if (targetInfo == null || targetInfo.packageName == null || targetInfo.packageName.length() == 0) {
            return;
        }
        Context context = activity.getBaseContext();
        int deep = 0;
        while (context instanceof ContextWrapper) {
            context = ((ContextWrapper) context).getBaseContext();
            deep++;
            if (deep >= 10) {
                return;
            }
        }
        try {
            Object loadedApk = VClient.get().getCurrentLoadedApk();
            Resources resources = getTargetActivityResources(activity, targetInfo);
            ClassLoader targetClassLoader = loadedApk == null ? null : LoadedApk.getClassLoader.call(loadedApk);
            if (loadedApk != null && mirror.android.app.ContextImpl.mPackageInfo != null) {
                mirror.android.app.ContextImpl.mPackageInfo.set(context, loadedApk);
            }
            if (targetClassLoader != null && mirror.android.app.ContextImpl.mClassLoader != null) {
                mirror.android.app.ContextImpl.mClassLoader.set(context, targetClassLoader);
            }
            if (resources != null && mirror.android.app.ContextImpl.mResources != null) {
                mirror.android.app.ContextImpl.mResources.set(context, resources);
            }
            if (resources != null && mirror.android.view.ContextThemeWrapper.mResources != null) {
                mirror.android.view.ContextThemeWrapper.mResources.set(activity, resources);
            }
            if (mirror.android.view.ContextThemeWrapper.mInflater != null) {
                mirror.android.view.ContextThemeWrapper.mInflater.set(activity, null);
            }
            if (resources != null && mirror.android.view.ContextThemeWrapper.mTheme != null) {
                mirror.android.view.ContextThemeWrapper.mTheme.set(activity, null);
            }
            if (resources != null && mirror.android.view.ContextThemeWrapper.mThemeResource != null) {
                mirror.android.view.ContextThemeWrapper.mThemeResource.set(activity, 0);
            }
            if (mirror.android.app.ContextImpl.mBasePackageName != null) {
                mirror.android.app.ContextImpl.mBasePackageName.set(context, targetInfo.packageName);
            }
            VClient.get().applyLimbusVisibleContextDirs(context, targetInfo.packageName);
            VClient.get().applyConnectivityServiceProxyIfNeeded(context, targetInfo.packageName);
        } catch (Throwable error) {
            Log.e("LimbusVA", "AppInstrumentation failed to restore activity context packageName="
                    + targetInfo.packageName, error);
        }
    }

    private Resources getTargetActivityResources(Activity activity, ActivityInfo targetInfo)
            throws PackageManager.NameNotFoundException {
        return activity.getPackageManager().getResourcesForApplication(targetInfo.applicationInfo);
    }

    @Override
    public void callActivityOnResume(Activity activity) {
        applyLimbusThreadContextClassLoader(mirror.android.app.Activity.mActivityInfo.get(activity), "callActivityOnResume");
        if (activity != null && LIMBUS_PACKAGE.equals(activity.getPackageName())) {
            LimbusOrientationManager.get().onResume(activity);
            scheduleLimbusUnityPlayerFocusHeal(activity);
        }
        super.callActivityOnResume(activity);
        Intent intent = activity.getIntent();
        if (intent != null) {
            Bundle bundle = intent.getBundleExtra("_VA_|_sender_");
            if (bundle != null) {
                IBinder callbackToken = BundleCompat.getBinder(bundle, "_VA_|_ui_callback_");
                IUiCallback callback = IUiCallback.Stub.asInterface(callbackToken);
                if (callback != null) {
                    try {
                        callback.onAppOpened(VClient.get().getCurrentPackage(), VUserHandle.myUserId());
                    } catch (RemoteException e) {
                        e.printStackTrace();
                    }
                }
                intent.removeExtra("_VA_|_sender_");
            }
        }
    }

    private boolean isOrientationLandscape(int requestedOrientation) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR2) {
            return (requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
                    || (requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
                    || (requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE)
                    || (requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE);
        } else {
            return (requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
                    || (requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
                    || (requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE);
        }
    }


    /**
     * 销毁目标 Activity，并释放仅包含 token 和父组件的 microG 调用方元信息。
     *
     * @param activity 即将销毁的目标页面
     */
    @Override
    public void callActivityOnDestroy(Activity activity) {
        try {
            if (activity != null && LIMBUS_PACKAGE.equals(activity.getPackageName())) {
                LimbusOrientationManager.get().onDestroy(activity);
            }
            super.callActivityOnDestroy(activity);
        } finally {
            // 保留目标 onDestroy 内的合法调用查询；生命周期返回或抛错后都不再持有该页面的身份。
            sMicrogSignInCallingActivities.remove(mirror.android.app.Activity.mToken.get(activity));
        }
    }

    @Override
    public void callActivityOnPause(Activity activity) {
        boolean isLimbus = activity != null && LIMBUS_PACKAGE.equals(activity.getPackageName());
        ScheduledFuture<?> stallDumpTask = null;
        if (isLimbus) {
            LimbusOrientationManager.get().onPause(activity);
            stallDumpTask = scheduleLimbusPauseStallDump();
        }
        try {
            super.callActivityOnPause(activity);
        } finally {
            if (stallDumpTask != null) {
                stallDumpTask.cancel(false);
            }
        }
    }

    /**
     * 当 UnityMain 发生原生死锁时，UnityPlayer.onPause() 会卡住约 2000ms 后超时。
     * 在 1200ms 节点由独立守护线程抓取 UnityMain/渲染线程原生调用栈与 Java 调用栈，正常切换时会被立刻取消且零开销。
     */
    private static ScheduledFuture<?> scheduleLimbusPauseStallDump() {
        try {
            return sLimbusPauseWatchdog.schedule(new Runnable() {
                @Override
                public void run() {
                    long now = android.os.SystemClock.uptimeMillis();
                    long previous = sLastLimbusStallDumpUptimeMs.get();
                    if (now - previous < LIMBUS_STALL_DUMP_COOLDOWN_MS) {
                        return;
                    }
                    if (!sLastLimbusStallDumpUptimeMs.compareAndSet(previous, now)) {
                        return;
                    }
                    int sampled = NativeEngine.dumpLimbusThreadBacktraces("onPause-stall-1200ms");
                    dumpLimbusJavaThreadStacks("onPause-stall-1200ms");
                    Log.w("LimbusVA", "Limbus onPause stalled >=1200ms; dumped native thread backtraces sampled=" + sampled);
                }
            }, LIMBUS_PAUSE_STALL_DUMP_DELAY_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable error) {
            Log.w("LimbusVA", "Unable to schedule Limbus onPause stall dump", error);
            return null;
        }
    }

    /**
     * 轻量采集关键线程（尤其是 UnityMain 与含 Process/exec 调用栈的线程）的 Java 调用栈，
     * 落盘至独立的 runtime-java_stack.log 并同步输出到 logcat，辅助定位 JNI 阻塞源头。
     */
    public static void dumpLimbusJavaThreadStacks(String reason) {
        try {
            Map<Thread, StackTraceElement[]> all = Thread.getAllStackTraces();
            StringBuilder sb = new StringBuilder(4096);
            sb.append("=== LimbusJavaStack ts=")
                    .append(System.currentTimeMillis())
                    .append(" pid=").append(android.os.Process.myPid())
                    .append(" reason=").append(reason)
                    .append(" totalThreads=").append(all.size())
                    .append(" ===\n");
            int dumped = 0;
            for (Map.Entry<Thread, StackTraceElement[]> entry : all.entrySet()) {
                Thread t = entry.getKey();
                StackTraceElement[] frames = entry.getValue();
                if (t == null || frames == null) {
                    continue;
                }
                String name = t.getName() != null ? t.getName() : "";
                boolean match = "main".equals(name)
                        || name.contains("Unity")
                        || name.contains("Thread-7")
                        || name.contains("Thread-8")
                        || name.contains("Thread-18")
                        || name.contains("Thread-27");
                if (!match) {
                    for (StackTraceElement f : frames) {
                        String cls = f.getClassName();
                        if (cls != null && (cls.contains("UNIXProcess")
                                || cls.contains("ProcessBuilder")
                                || cls.contains("ProcessImpl")
                                || cls.contains("appsealing")
                                || cls.contains("UnityPlayer"))) {
                            match = true;
                            break;
                        }
                    }
                }
                if (!match) {
                    continue;
                }
                sb.append("  thread=\"").append(name)
                        .append("\" id=").append(t.getId())
                        .append(" state=").append(t.getState())
                        .append(" frames=").append(frames.length)
                        .append('\n');
                int limit = Math.min(frames.length, 32);
                for (int i = 0; i < limit; i++) {
                    sb.append("    at ").append(frames[i].toString()).append('\n');
                }
                dumped++;
                if (dumped >= 16) {
                    break;
                }
            }
            String payload = sb.toString();
            Log.w("LimbusVA", payload);
            java.io.File outFile = new java.io.File(
                    "/data/user/0/io.limbuspe.box/no_backup/diagnostics/runtime-java_stack.log");
            java.io.File parent = outFile.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            java.io.FileOutputStream fos = new java.io.FileOutputStream(outFile, true);
            try {
                fos.write(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } finally {
                fos.close();
            }
        } catch (Throwable error) {
            Log.w("LimbusVA", "Unable to dump Limbus Java thread stacks reason=" + reason, error);
        }
    }


    @Override
    public void callApplicationOnCreate(Application app) {
        checkActivityCallback();
        super.callApplicationOnCreate(app);
    }

    @Override
    public ActivityResult execStartActivity(Context context, IBinder iBinder, IBinder iBinder2, Activity activity, Intent intent, int i, Bundle bundle) throws Throwable {
        return super.execStartActivity(context, iBinder, iBinder2, activity, intent, i, bundle);
    }

    @Override
    public ActivityResult execStartActivity(Context context, IBinder iBinder, IBinder iBinder2, String str, Intent intent, int i, Bundle bundle) throws Throwable {
        return super.execStartActivity(context, iBinder, iBinder2, str, intent, i, bundle);
    }

    @Override
    public ActivityResult execStartActivity(Context context, IBinder iBinder, IBinder iBinder2, Fragment fragment, Intent intent, int i) throws Throwable {
        return super.execStartActivity(context, iBinder, iBinder2, fragment, intent, i);
    }

    @Override
    public ActivityResult execStartActivity(Context context, IBinder iBinder, IBinder iBinder2, Activity activity, Intent intent, int i) throws Throwable {
        return super.execStartActivity(context, iBinder, iBinder2, activity, intent, i);
    }

    @Override
    public ActivityResult execStartActivity(Context context, IBinder iBinder, IBinder iBinder2, Fragment fragment, Intent intent, int i, Bundle bundle) throws Throwable {
        return super.execStartActivity(context, iBinder, iBinder2, fragment, intent, i, bundle);
    }

    @Override
    public ActivityResult execStartActivity(Context context, IBinder iBinder, IBinder iBinder2, Activity activity, Intent intent, int i, Bundle bundle, UserHandle userHandle) throws Throwable {
        return super.execStartActivity(context, iBinder, iBinder2, activity, intent, i, bundle, userHandle);
    }
	
	public Activity newActivity(ClassLoader cl, String className, Intent intent) throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        Log.i("LimbusVA", "AppInstrumentation newActivity className=" + className
                + " intent=" + intent
                + " isStub=" + StubManifest.isStubActivity(className)
                + " appRunning=" + VClient.get().isAppRunning());
        if (intent != null && StubManifest.isStubActivity(className)) {
            StubActivityRecord record = new StubActivityRecord(intent);
            Log.i("LimbusVA", "AppInstrumentation stub record targetIntent=" + record.intent
                    + " info=" + record.info
                    + " userId=" + record.userId
                    + " token=" + record.virtualToken);
            if (record.intent != null && record.info != null) {
                // Android 16/ColorOS 可能在 ContentProvider 预热进程被回收后，直接用同名新进程
                // 承接已经排队的 Activity 事务。此时 Stub 记录仍然有效，但 VClient 配置已随旧
                // 进程丢失，必须先用记录中的准确虚拟用户重新向服务端登记当前进程。
                recoverClientConfigIfNeeded(record.info, record.userId);
                if (!VClient.get().isAppRunning()) {
                    Log.i("LimbusVA", "AppInstrumentation bind application before target activity package="
                            + record.info.packageName + " process=" + record.info.processName);
                    VClient.get().bindApplication(record.info.packageName, record.info.processName);
                }
                ClassLoader appClassLoader = getTargetActivityClassLoader(record.info.applicationInfo);
                record.intent.setExtrasClassLoader(appClassLoader);
                try {
                    appClassLoader.loadClass(record.info.name);
                } catch (ClassNotFoundException error) {
                    intent.putExtra("_VA_|_target_class_missing_", true);
                    Log.e("LimbusVA", "AppInstrumentation target activity class missing; keep stub for diagnostic className="
                            + record.info.name, error);
                    return super.newActivity(cl, className, intent);
                }
                setThreadContextClassLoader(appClassLoader, "newActivity");
                Activity activity = super.newActivity(appClassLoader, record.info.name, record.intent);
                pendingStubRecords.put(activity, record);
                return activity;
            }
        }
        try {
            return super.newActivity(cl, className, intent);
        } catch (ClassNotFoundException e) {
            return root.newActivity(cl, className, intent);
        }
    }

    /**
     * 在目标 Activity 实例化前恢复当前 Stub 进程的虚拟客户端配置。
     *
     * <p>服务端最初会通过 ShadowContentProvider 初始化进程，但部分 Android 16 厂商系统
     * 会在 Activity 已入队后回收该预热进程，并以相同进程名启动一个全新的 Activity
     * 进程。新进程没有旧进程内存中的 {@link ClientConfig}，因此这里使用 Stub 记录携带的
     * 虚拟用户 ID 重新登记，避免把正常的系统重启误判为 “Unrecorded process”。</p>
     *
     * @param activityInfo 即将实例化的虚拟目标 Activity 信息
     * @param userId Stub 启动记录中的虚拟用户 ID
     */
    private void recoverClientConfigIfNeeded(ActivityInfo activityInfo, int userId) {
        VClient client = VClient.get();
        if (client.getClientConfig() != null) {
            return;
        }

        String processName = activityInfo.processName != null
                ? activityInfo.processName
                : activityInfo.packageName;
        Log.w("LimbusVA", "Recovering missing client config before activity creation package="
                + activityInfo.packageName + " process=" + processName + " userId=" + userId);

        ClientConfig recovered = VActivityManager.get().initProcess(
                activityInfo.packageName,
                processName,
                userId,
                VActivityManager.PROCESS_TYPE_ACTIVITY
        );

        // 正常情况下 Provider 调用已在当前进程写入配置；此赋值只兜底处理厂商系统
        // 将 Provider 调用转交到其他线程或返回值先于本地状态可见的异常时序。
        if (client.getClientConfig() == null && recovered != null) {
            client.initProcess(recovered);
        }
        if (client.getClientConfig() == null) {
            throw new RuntimeException("Unable to recover virtual process: " + processName);
        }
    }

    private ClassLoader getTargetActivityClassLoader(android.content.pm.ApplicationInfo appInfo) {
        ClassLoader classLoader = null;
        if (VClient.get().isAppRunning()) {
            try {
                classLoader = VClient.get().getClassLoader();
            } catch (Throwable error) {
                Log.w("LimbusVA", "AppInstrumentation unable to use bound LoadedApk classloader", error);
            }
        }
        if (classLoader == null) {
            classLoader = VClient.get().getClassLoader(appInfo);
        }
        return classLoader;
    }

    private void applyLimbusThreadContextClassLoader(ActivityInfo activityInfo, String reason) {
        if (activityInfo == null || activityInfo.applicationInfo == null
                || !"com.ProjectMoon.LimbusCompany".equals(activityInfo.packageName)) {
            return;
        }
        ClassLoader classLoader = getTargetActivityClassLoader(activityInfo.applicationInfo);
        setThreadContextClassLoader(classLoader, reason);
    }

    private void setThreadContextClassLoader(ClassLoader classLoader, String reason) {
        if (classLoader == null) {
            return;
        }
        try {
            Thread thread = Thread.currentThread();
            ClassLoader oldLoader = thread.getContextClassLoader();
            if (oldLoader != classLoader) {
                thread.setContextClassLoader(classLoader);
            }
        } catch (Throwable error) {
            Log.w("LimbusVA", "Failed to set Limbus activity thread context classloader reason=" + reason, error);
        }
    }
    private void scheduleLimbusUnityPlayerFocusHeal(final Activity activity) {
        if (activity == null || !LIMBUS_PACKAGE.equals(activity.getPackageName())) {
            return;
        }
        android.view.View decor = null;
        try {
            decor = activity.getWindow() != null ? activity.getWindow().peekDecorView() : null;
        } catch (Throwable ignored) {}
        if (decor == null) {
            return;
        }
        final android.view.View finalDecor = decor;
        final Runnable healTask = new Runnable() {
            @Override
            public void run() {
                healLimbusUnityPlayerFocus(activity, finalDecor);
            }
        };
        finalDecor.postDelayed(healTask, 100);
        finalDecor.postDelayed(healTask, 350);
        finalDecor.postDelayed(healTask, 800);
    }

    private void healLimbusUnityPlayerFocus(Activity activity, android.view.View decor) {
        if (activity == null || activity.isFinishing()) {
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1 && activity.isDestroyed()) {
                return;
            }
        } catch (Throwable ignored) {}
        try {
            if (decor != null && !decor.hasFocus()) {
                decor.requestFocus();
            }
            activity.onWindowFocusChanged(true);
        } catch (Throwable error) {
            Log.w("LimbusVA", "Failed to heal activity window focus", error);
        }

        try {
            Field unityPlayerField = null;
            Class<?> clazz = activity.getClass();
            while (clazz != null && clazz != Activity.class) {
                try {
                    unityPlayerField = clazz.getDeclaredField("mUnityPlayer");
                    unityPlayerField.setAccessible(true);
                    break;
                } catch (NoSuchFieldException e) {
                    clazz = clazz.getSuperclass();
                }
            }
            if (unityPlayerField != null) {
                Object player = unityPlayerField.get(activity);
                if (player != null) {
                    try {
                        Method focusMethod = player.getClass().getMethod("windowFocusChanged", boolean.class);
                        focusMethod.setAccessible(true);
                        focusMethod.invoke(player, true);
                    } catch (Throwable ignored) {}
                    try {
                        Method resumeMethod = player.getClass().getMethod("resume");
                        resumeMethod.setAccessible(true);
                        resumeMethod.invoke(player);
                    } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable error) {
            Log.w("LimbusVA", "Failed to heal UnityPlayer focus", error);
        }
    }

}
