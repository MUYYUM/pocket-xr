// PC VR on an Android XR device (the XREAL Aura's puck): ALVR's client inside an OpenXR session of Pocket XR's own.
//
// On a phone Pocket XR draws PC VR itself, on glasses it drives (pocketxr_alvr.cpp). On Android XR the system owns the
// glasses, so this runs ALVR's own OpenXR client loop, as ALVR's Android XR app would: ALVR's OpenGL drawing
// (alvr_*_opengl) makes an EGL context of its own, the OpenXR session is made on that context, and ALVR draws its lobby
// and each decoded frame straight into the session's swapchain images. The runtime gives the head pose and turns each
// frame from the pose the PC drew it for to the head now (each projection view carries that pose).
//
// One thread does all of it: OpenXR, ALVR's events, tracking and drawing. Kotlin (pcvr/PcVrXrActivity.kt) starts and
// stops it, and gives it a line for the lobby while the PC helper starts SteamVR.

#include <jni.h>
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#define XR_USE_PLATFORM_ANDROID
#define XR_USE_GRAPHICS_API_OPENGL_ES
#define XR_USE_TIMESPEC
// The Khronos loader (libopenxr_loader.so, from its Maven package) is opened only here, when PC VR starts on an Android
// XR device: nothing links it, so phones never load it.
#define XR_NO_PROTOTYPES
#include <openxr/openxr.h>
#include <openxr/openxr_platform.h>
#include <android/log.h>
#include <dlfcn.h>
#include <time.h>
#include <unistd.h>

#include <atomic>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "alvr/alvr_client_core.h"

#define TAG "PocketXrPcVrXr"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)

namespace {

JavaVM *g_vm = nullptr;
jobject g_activity = nullptr;
std::thread g_thread;
std::atomic<bool> g_quit{false};
// 0 starting, 1 lobby, 2 streaming, 3 ended, 4 failed.
std::atomic<int> g_state{0};
std::mutex g_text_mutex;
std::string g_status;  // the PC helper's line, from Kotlin
std::string g_error;   // why it failed
std::string g_hostname;
bool g_status_changed = false;
bool g_hands_allowed = false;
// The world space asked for (a test switch, PcVrXrActivity's "space" extra): 0 the best offered, 1 local, 2 stage,
// 3 local floor, 4 Android XR's unbounded space.
int g_space_choice = 0;
// XR_ANDROID_unbounded_reference_space, newer than these headers (extension 468).
constexpr const char *kUnboundedExt = "XR_ANDROID_unbounded_reference_space";
constexpr XrReferenceSpaceType kUnboundedSpace = static_cast<XrReferenceSpaceType>(1000467000);

// Quest Touch inputs, the controllers ALVR presents to SteamVR (as on a phone, pocketxr_alvr.cpp); index 0 left.
struct HandIds {
    uint64_t device, trigger_value, trigger_touch;
};
HandIds g_hand_ids[2];
uint64_t g_profile_inputs[26];
int g_profile_count = 0;

void make_hand_ids() {
    if (g_profile_count > 0) return;
    const char *side[2] = {"/user/hand/left", "/user/hand/right"};
    const char *primary[2] = {"x", "a"};
    const char *secondary[2] = {"y", "b"};
    const char *menu[2] = {"menu", "system"};
    char path[96];
    for (int h = 0; h < 2; ++h) {
        auto id = [&](const char *part) {
            snprintf(path, sizeof(path), "%s/input/%s", side[h], part);
            return alvr_path_string_to_id(path);
        };
        char p[32];
        g_hand_ids[h].device = alvr_path_string_to_id(side[h]);
        g_hand_ids[h].trigger_value = id("trigger/value");
        g_hand_ids[h].trigger_touch = id("trigger/touch");
        snprintf(p, sizeof(p), "%s/click", primary[h]);
        g_profile_inputs[g_profile_count++] = id(p);
        snprintf(p, sizeof(p), "%s/touch", primary[h]);
        g_profile_inputs[g_profile_count++] = id(p);
        snprintf(p, sizeof(p), "%s/click", secondary[h]);
        g_profile_inputs[g_profile_count++] = id(p);
        snprintf(p, sizeof(p), "%s/touch", secondary[h]);
        g_profile_inputs[g_profile_count++] = id(p);
        snprintf(p, sizeof(p), "%s/click", menu[h]);
        g_profile_inputs[g_profile_count++] = id(p);
        g_profile_inputs[g_profile_count++] = id("squeeze/value");
        g_profile_inputs[g_profile_count++] = g_hand_ids[h].trigger_value;
        g_profile_inputs[g_profile_count++] = g_hand_ids[h].trigger_touch;
        g_profile_inputs[g_profile_count++] = id("thumbstick/x");
        g_profile_inputs[g_profile_count++] = id("thumbstick/y");
        g_profile_inputs[g_profile_count++] = id("thumbstick/click");
        g_profile_inputs[g_profile_count++] = id("thumbstick/touch");
        g_profile_inputs[g_profile_count++] = id("thumbrest/touch");
    }
}

// q * r
XrQuaternionf mul(const XrQuaternionf &q, const XrQuaternionf &r) {
    return XrQuaternionf{q.w * r.x + q.x * r.w + q.y * r.z - q.z * r.y, q.w * r.y - q.x * r.z + q.y * r.w + q.z * r.x,
                         q.w * r.z + q.x * r.y - q.y * r.x + q.z * r.w, q.w * r.w - q.x * r.x - q.y * r.y - q.z * r.z};
}

XrVector3f rotate(const XrQuaternionf &q, const XrVector3f &v) {
    const XrQuaternionf p{v.x, v.y, v.z, 0.0f};
    const XrQuaternionf c{-q.x, -q.y, -q.z, q.w};
    const XrQuaternionf r = mul(mul(q, p), c);
    return XrVector3f{r.x, r.y, r.z};
}

void fail(const std::string &why) {
    LOGW("%s", why.c_str());
    std::lock_guard<std::mutex> lock(g_text_mutex);
    g_error = why;
}

// The OpenXR functions used, each looked up through the loader's xrGetInstanceProcAddr.
#define XR_GLOBAL_FUNCTIONS(X) X(xrEnumerateInstanceExtensionProperties) X(xrCreateInstance)
#define XR_INSTANCE_FUNCTIONS(X)                                                                                      \
    X(xrGetInstanceProperties) X(xrGetSystem) X(xrGetSystemProperties) X(xrEnumerateViewConfigurationViews)            \
    X(xrCreateSession) X(xrEnumerateReferenceSpaces) X(xrCreateReferenceSpace) X(xrEnumerateSwapchainFormats)          \
    X(xrCreateSwapchain) X(xrEnumerateSwapchainImages) X(xrDestroySwapchain) X(xrPollEvent) X(xrBeginSession)          \
    X(xrEndSession) X(xrLocateSpace) X(xrLocateViews) X(xrAcquireSwapchainImage) X(xrWaitSwapchainImage)               \
    X(xrReleaseSwapchainImage) X(xrWaitFrame) X(xrBeginFrame) X(xrEndFrame) X(xrDestroySpace) X(xrDestroySession)      \
    X(xrDestroyInstance)
#define XR_DECLARE(f) PFN_##f f = nullptr;
PFN_xrGetInstanceProcAddr xrGetInstanceProcAddr = nullptr;
XR_GLOBAL_FUNCTIONS(XR_DECLARE)
XR_INSTANCE_FUNCTIONS(XR_DECLARE)

bool load_functions(XrInstance instance) {
#define XR_LOAD(f)                                                                                              \
    if (XR_FAILED(xrGetInstanceProcAddr(instance, #f, reinterpret_cast<PFN_xrVoidFunction *>(&f))) || !f) { \
        fail(std::string("The OpenXR loader has no ") + #f);                                                \
        return false;                                                                                       \
    }
    if (instance == XR_NULL_HANDLE) {
        XR_GLOBAL_FUNCTIONS(XR_LOAD)
    } else {
        XR_INSTANCE_FUNCTIONS(XR_LOAD)
    }
#undef XR_LOAD
    return true;
}

#define XR_CHECK(call)                                                                \
    do {                                                                                \
        XrResult r_ = (call);                                                           \
        if (XR_FAILED(r_)) {                                                            \
            fail(std::string(#call) + " failed: " + std::to_string(static_cast<int>(r_))); \
            return false;                                                               \
        }                                                                               \
    } while (0)

// Each eye's swapchain and its GL textures.
struct EyeChains {
    XrSwapchain chain[2] = {XR_NULL_HANDLE, XR_NULL_HANDLE};
    std::vector<uint32_t> textures[2];
    const uint32_t *ptrs[2] = {nullptr, nullptr};
    uint32_t width = 0, height = 0;
};

AlvrQuat quat(const XrQuaternionf &q) { return AlvrQuat{q.x, q.y, q.z, q.w}; }
XrQuaternionf xr_quat(const AlvrQuat &q) { return XrQuaternionf{q.x, q.y, q.z, q.w}; }
AlvrFov fov(const XrFovf &f) { return AlvrFov{f.angleLeft, f.angleRight, f.angleUp, f.angleDown}; }
XrFovf xr_fov(const AlvrFov &f) { return XrFovf{f.left, f.right, f.up, f.down}; }

class Client {
public:
    bool run();
    void cleanup();

private:
    bool start_xr();
    bool start_alvr();
    bool start_session();
    bool make_chains(EyeChains &c, uint32_t w, uint32_t h);
    void destroy_chains(EyeChains &c);
    bool poll_xr();
    void poll_alvr();
    void send_tracking();
    void frame();
    void draw_lobby(const XrView *views, XrCompositionLayerProjectionView *out);
    bool draw_stream(XrTime display_time, XrCompositionLayerProjectionView *out);
    XrTime now() const;
    void update_hud();

    XrInstance instance_ = XR_NULL_HANDLE;
    XrSystemId system_ = XR_NULL_SYSTEM_ID;
    XrSession session_ = XR_NULL_HANDLE;
    XrSpace world_ = XR_NULL_HANDLE;
    XrSpace head_ = XR_NULL_HANDLE;
    XrSessionState state_ = XR_SESSION_STATE_UNKNOWN;
    bool running_ = false;
    bool exit_ = false;
    bool has_timespec_ = false;
    bool has_local_floor_ = false;
    bool has_refresh_ = false;
    bool has_unbounded_ = false;
    // ALVR's context: its drawing library lets go of it after each draw, and the runtime needs it current at the
    // end of each frame (else it falls back to glFinish, logged every frame).
    EGLDisplay egl_display_ = EGL_NO_DISPLAY;
    EGLContext egl_context_ = EGL_NO_CONTEXT;
    EGLSurface egl_surface_ = EGL_NO_SURFACE;
    void bind() {
        if (egl_context_ != EGL_NO_CONTEXT && eglGetCurrentContext() != egl_context_)
            eglMakeCurrent(egl_display_, egl_surface_, egl_surface_, egl_context_);
    }
    XrSpaceLocationFlags head_flags_ = 0;
    XrVector3f head_pos_{};
    bool has_hands_ = false;
    bool has_aim_ = false;
    XrHandTrackerEXT hand_[2] = {XR_NULL_HANDLE, XR_NULL_HANDLE};
    PFN_xrCreateHandTrackerEXT create_hand_ = nullptr;
    PFN_xrDestroyHandTrackerEXT destroy_hand_ = nullptr;
    PFN_xrLocateHandJointsEXT locate_hand_ = nullptr;
    bool pinch_sent_[2] = {false, false};
    bool hand_seen_[2] = {false, false};
    void start_hands();
    int locate_hands(XrTime t, AlvrDeviceMotion *motions, AlvrPose (*joints)[26]);
    // In a LOCAL space the head starts at 0; SteamVR expects a standing head, so it is raised by this.
    float height_offset_ = 0.0f;
    PFN_xrConvertTimespecTimeToTimeKHR to_xr_time_ = nullptr;
    uint32_t view_w_ = 0, view_h_ = 0;
    float refresh_ = 60.0f;

    bool alvr_up_ = false;
    bool gl_up_ = false;
    EyeChains lobby_;
    EyeChains stream_;
    bool streaming_ = false;
    bool stream_ready_ = false;
    bool decoder_made_ = false;
    bool have_meta_ = false;
    AlvrVideoFrameMetadata meta_{};
    AlvrFoveatedEncodingParams foveation_{};
    bool foveation_on_ = false;
    uint32_t stream_w_ = 0, stream_h_ = 0;
    uint64_t head_id_ = 0;
    AlvrViewParams sent_views_[2]{};
    bool views_sent_ = false;
    uint64_t frames_ = 0;
    uint64_t new_frames_ = 0;
    XrTime stats_since_ = 0;
};

XrTime Client::now() const {
    timespec ts{};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    if (to_xr_time_ != nullptr) {
        XrTime t = 0;
        if (XR_SUCCEEDED(to_xr_time_(instance_, &ts, &t))) return t;
    }
    return static_cast<XrTime>(ts.tv_sec) * 1000000000LL + ts.tv_nsec;
}

bool Client::start_xr() {
    void *loader_lib = dlopen("libopenxr_loader.so", RTLD_NOW | RTLD_LOCAL);
    if (loader_lib == nullptr) {
        fail(std::string("No OpenXR loader: ") + dlerror());
        return false;
    }
    xrGetInstanceProcAddr = reinterpret_cast<PFN_xrGetInstanceProcAddr>(dlsym(loader_lib, "xrGetInstanceProcAddr"));
    if (xrGetInstanceProcAddr == nullptr) {
        fail("The OpenXR loader has no xrGetInstanceProcAddr");
        return false;
    }
    if (!load_functions(XR_NULL_HANDLE)) return false;
    PFN_xrInitializeLoaderKHR init_loader = nullptr;
    XR_CHECK(xrGetInstanceProcAddr(XR_NULL_HANDLE, "xrInitializeLoaderKHR",
                                   reinterpret_cast<PFN_xrVoidFunction *>(&init_loader)));
    XrLoaderInitInfoAndroidKHR loader{XR_TYPE_LOADER_INIT_INFO_ANDROID_KHR};
    loader.applicationVM = g_vm;
    loader.applicationContext = g_activity;
    XR_CHECK(init_loader(reinterpret_cast<const XrLoaderInitInfoBaseHeaderKHR *>(&loader)));

    uint32_t count = 0;
    XR_CHECK(xrEnumerateInstanceExtensionProperties(nullptr, 0, &count, nullptr));
    std::vector<XrExtensionProperties> props(count, {XR_TYPE_EXTENSION_PROPERTIES});
    XR_CHECK(xrEnumerateInstanceExtensionProperties(nullptr, count, &count, props.data()));
    auto has = [&](const char *name) {
        for (auto &p : props)
            if (strcmp(p.extensionName, name) == 0) return true;
        return false;
    };
    std::vector<const char *> want = {XR_KHR_ANDROID_CREATE_INSTANCE_EXTENSION_NAME, XR_KHR_OPENGL_ES_ENABLE_EXTENSION_NAME};
    if (!has(XR_KHR_OPENGL_ES_ENABLE_EXTENSION_NAME)) {
        fail("The OpenXR runtime has no OpenGL ES");
        return false;
    }
    has_timespec_ = has(XR_KHR_CONVERT_TIMESPEC_TIME_EXTENSION_NAME);
    if (has_timespec_) want.push_back(XR_KHR_CONVERT_TIMESPEC_TIME_EXTENSION_NAME);
    has_local_floor_ = has(XR_EXT_LOCAL_FLOOR_EXTENSION_NAME);
    if (has_local_floor_) want.push_back(XR_EXT_LOCAL_FLOOR_EXTENSION_NAME);
    // Hands, when Android allowed them (android.permission.HAND_TRACKING): the joints, and the runtime's own aim and pinch.
    has_hands_ = g_hands_allowed && has(XR_EXT_HAND_TRACKING_EXTENSION_NAME);
    if (has_hands_) want.push_back(XR_EXT_HAND_TRACKING_EXTENSION_NAME);
    has_aim_ = has_hands_ && has(XR_FB_HAND_TRACKING_AIM_EXTENSION_NAME);
    if (has_aim_) want.push_back(XR_FB_HAND_TRACKING_AIM_EXTENSION_NAME);
    has_unbounded_ = g_space_choice == 4 && has(kUnboundedExt);
    if (has_unbounded_) want.push_back(kUnboundedExt);
    has_refresh_ = has(XR_FB_DISPLAY_REFRESH_RATE_EXTENSION_NAME);
    if (has_refresh_) want.push_back(XR_FB_DISPLAY_REFRESH_RATE_EXTENSION_NAME);
    std::string list;
    for (auto &p : props) {
        list += std::string(p.extensionName) + " ";
        if (list.size() > 600) {
            LOGI("runtime extensions: %s", list.c_str());
            list.clear();
        }
    }
    if (!list.empty()) LOGI("runtime extensions: %s", list.c_str());

    XrInstanceCreateInfoAndroidKHR android{XR_TYPE_INSTANCE_CREATE_INFO_ANDROID_KHR};
    android.applicationVM = g_vm;
    android.applicationActivity = g_activity;
    XrInstanceCreateInfo info{XR_TYPE_INSTANCE_CREATE_INFO};
    info.next = &android;
    strncpy(info.applicationInfo.applicationName, "Pocket XR PC VR", XR_MAX_APPLICATION_NAME_SIZE - 1);
    info.applicationInfo.applicationVersion = 1;
    strncpy(info.applicationInfo.engineName, "ALVR", XR_MAX_ENGINE_NAME_SIZE - 1);
    info.applicationInfo.apiVersion = XR_MAKE_VERSION(1, 0, 34);
    info.enabledExtensionCount = static_cast<uint32_t>(want.size());
    info.enabledExtensionNames = want.data();
    XR_CHECK(xrCreateInstance(&info, &instance_));
    if (!load_functions(instance_)) return false;

    XrInstanceProperties ip{XR_TYPE_INSTANCE_PROPERTIES};
    if (XR_SUCCEEDED(xrGetInstanceProperties(instance_, &ip)))
        LOGI("OpenXR runtime: %s %u.%u.%u", ip.runtimeName, XR_VERSION_MAJOR(ip.runtimeVersion),
             XR_VERSION_MINOR(ip.runtimeVersion), XR_VERSION_PATCH(ip.runtimeVersion));
    if (has_timespec_)
        xrGetInstanceProcAddr(instance_, "xrConvertTimespecTimeToTimeKHR",
                              reinterpret_cast<PFN_xrVoidFunction *>(&to_xr_time_));

    XrSystemGetInfo sys{XR_TYPE_SYSTEM_GET_INFO};
    sys.formFactor = XR_FORM_FACTOR_HEAD_MOUNTED_DISPLAY;
    XR_CHECK(xrGetSystem(instance_, &sys, &system_));
    XrSystemProperties sp{XR_TYPE_SYSTEM_PROPERTIES};
    if (XR_SUCCEEDED(xrGetSystemProperties(instance_, system_, &sp)))
        LOGI("system: %s, orientation tracking %d, position tracking %d", sp.systemName,
             sp.trackingProperties.orientationTracking, sp.trackingProperties.positionTracking);

    uint32_t n = 0;
    XR_CHECK(xrEnumerateViewConfigurationViews(instance_, system_, XR_VIEW_CONFIGURATION_TYPE_PRIMARY_STEREO, 0, &n, nullptr));
    std::vector<XrViewConfigurationView> views(n, {XR_TYPE_VIEW_CONFIGURATION_VIEW});
    XR_CHECK(xrEnumerateViewConfigurationViews(instance_, system_, XR_VIEW_CONFIGURATION_TYPE_PRIMARY_STEREO, n, &n, views.data()));
    if (n < 2) {
        fail("No stereo view");
        return false;
    }
    view_w_ = views[0].recommendedImageRectWidth;
    view_h_ = views[0].recommendedImageRectHeight;
    LOGI("view: %ux%u per eye recommended, at most %ux%u", view_w_, view_h_, views[0].maxImageRectWidth,
         views[0].maxImageRectHeight);

    PFN_xrGetOpenGLESGraphicsRequirementsKHR reqs_fn = nullptr;
    XR_CHECK(xrGetInstanceProcAddr(instance_, "xrGetOpenGLESGraphicsRequirementsKHR",
                                   reinterpret_cast<PFN_xrVoidFunction *>(&reqs_fn)));
    XrGraphicsRequirementsOpenGLESKHR reqs{XR_TYPE_GRAPHICS_REQUIREMENTS_OPENGL_ES_KHR};
    XR_CHECK(reqs_fn(instance_, system_, &reqs));
    return true;
}

bool Client::start_alvr() {
    alvr_initialize_android_context(g_vm, g_activity);
    alvr_initialize_logging();
    // The display's rate (60 when the runtime doesn't say). A different rate or size from the last device makes the
    // PC's ALVR restart SteamVR once.
    const float rates[1] = {refresh_};
    AlvrClientCapabilities caps{};
    caps.default_view_width = view_w_;
    caps.default_view_height = view_h_;
    caps.max_view_width = view_w_;
    caps.max_view_height = view_h_;
    caps.refresh_rates = rates;
    caps.refresh_rates_count = 1;
    caps.foveated_encoding = false;
    caps.encoder_high_profile = true;
    caps.encoder_10_bits = false;
    caps.encoder_av1 = false;
    caps.prefer_10bit = false;
    caps.preferred_encoding_gamma = 1.0f;
    caps.prefer_hdr = false;
    alvr_initialize(caps);
    alvr_resume();
    alvr_up_ = true;
    head_id_ = alvr_path_string_to_id("/user/head");
    make_hand_ids();
    char host[128] = {0};
    alvr_hostname(host);
    {
        std::lock_guard<std::mutex> lock(g_text_mutex);
        g_hostname = host;
    }
    LOGI("ALVR started: %ux%u per eye at %.0f a second, shown to the PC as %s", view_w_, view_h_, refresh_, host);
    return true;
}

bool Client::start_session() {
    // ALVR's drawing makes its own EGL context current here; the session is made on it, so ALVR draws straight into
    // the session's images.
    alvr_initialize_opengl();
    gl_up_ = true;
    EGLDisplay display = eglGetCurrentDisplay();
    EGLContext context = eglGetCurrentContext();
    if (display == EGL_NO_DISPLAY || context == EGL_NO_CONTEXT) {
        fail("ALVR made no EGL context");
        return false;
    }
    EGLint config_id = 0;
    eglQueryContext(display, context, EGL_CONFIG_ID, &config_id);
    const EGLint attrs[] = {EGL_CONFIG_ID, config_id, EGL_NONE};
    egl_display_ = display;
    egl_context_ = context;
    egl_surface_ = eglGetCurrentSurface(EGL_DRAW);
    EGLConfig config = nullptr;
    EGLint found = 0;
    if (!eglChooseConfig(display, attrs, &config, 1, &found) || found < 1) {
        fail("No EGL config for ALVR's context");
        return false;
    }
    XrGraphicsBindingOpenGLESAndroidKHR binding{XR_TYPE_GRAPHICS_BINDING_OPENGL_ES_ANDROID_KHR};
    binding.display = display;
    binding.config = config;
    binding.context = context;
    XrSessionCreateInfo info{XR_TYPE_SESSION_CREATE_INFO};
    info.next = &binding;
    info.systemId = system_;
    XR_CHECK(xrCreateSession(instance_, &info, &session_));

    uint32_t n = 0;
    XR_CHECK(xrEnumerateReferenceSpaces(session_, 0, &n, nullptr));
    std::vector<XrReferenceSpaceType> spaces(n);
    XR_CHECK(xrEnumerateReferenceSpaces(session_, n, &n, spaces.data()));
    auto offers = [&](XrReferenceSpaceType t) {
        for (auto s : spaces)
            if (s == t) return true;
        return false;
    };
    std::string offered;
    for (auto s : spaces) offered += std::to_string(static_cast<int>(s)) + " ";
    LOGI("reference spaces offered: %s(space asked: %d)", offered.c_str(), g_space_choice);
    XrReferenceSpaceType type = XR_REFERENCE_SPACE_TYPE_LOCAL;
    const char *name = "local, raised 1.6 m";
    height_offset_ = 1.6f;
    if (g_space_choice == 1) {
        // local, as above
    } else if (g_space_choice == 2 && offers(XR_REFERENCE_SPACE_TYPE_STAGE)) {
        type = XR_REFERENCE_SPACE_TYPE_STAGE;
        name = "stage (asked)";
        height_offset_ = 0.0f;
    } else if (g_space_choice == 4 && has_unbounded_ && offers(kUnboundedSpace)) {
        type = kUnboundedSpace;
        name = "unbounded, raised 1.6 m (asked)";
    } else if (has_local_floor_ && offers(XR_REFERENCE_SPACE_TYPE_LOCAL_FLOOR_EXT)) {
        type = XR_REFERENCE_SPACE_TYPE_LOCAL_FLOOR_EXT;
        name = "local floor";
        height_offset_ = 0.0f;
    } else if (offers(XR_REFERENCE_SPACE_TYPE_STAGE)) {
        type = XR_REFERENCE_SPACE_TYPE_STAGE;
        name = "stage";
        height_offset_ = 0.0f;
    }
    XrReferenceSpaceCreateInfo space{XR_TYPE_REFERENCE_SPACE_CREATE_INFO};
    space.referenceSpaceType = type;
    space.poseInReferenceSpace.orientation.w = 1.0f;
    XR_CHECK(xrCreateReferenceSpace(session_, &space, &world_));
    space.referenceSpaceType = XR_REFERENCE_SPACE_TYPE_VIEW;
    XR_CHECK(xrCreateReferenceSpace(session_, &space, &head_));
    LOGI("session made on ALVR's context; world space: %s", name);

    uint32_t formats_n = 0;
    XR_CHECK(xrEnumerateSwapchainFormats(session_, 0, &formats_n, nullptr));
    std::vector<int64_t> formats(formats_n);
    XR_CHECK(xrEnumerateSwapchainFormats(session_, formats_n, &formats_n, formats.data()));
    bool rgba8 = false;
    for (auto f : formats) rgba8 = rgba8 || f == GL_RGBA8;
    if (!rgba8) {
        fail("The runtime offers no RGBA8 swapchain");
        return false;
    }
    if (!make_chains(lobby_, view_w_, view_h_)) return false;

    // The display's own rate, so the PC sends a frame for every refresh (the Aura's puck: 72).
    if (has_refresh_) {
        PFN_xrGetDisplayRefreshRateFB get_rate = nullptr;
        xrGetInstanceProcAddr(instance_, "xrGetDisplayRefreshRateFB", reinterpret_cast<PFN_xrVoidFunction *>(&get_rate));
        float rate = 0.0f;
        if (get_rate != nullptr && XR_SUCCEEDED(get_rate(session_, &rate)) && rate >= 59.0f && rate <= 121.0f) refresh_ = rate;
        LOGI("display refresh: %.1f a second", rate);
    }
    return true;
}

bool Client::make_chains(EyeChains &c, uint32_t w, uint32_t h) {
    for (int eye = 0; eye < 2; ++eye) {
        XrSwapchainCreateInfo info{XR_TYPE_SWAPCHAIN_CREATE_INFO};
        // RGBA8: the format ALVR's C interface draws in (SDR_FORMAT_GL).
        info.usageFlags = XR_SWAPCHAIN_USAGE_COLOR_ATTACHMENT_BIT | XR_SWAPCHAIN_USAGE_SAMPLED_BIT;
        info.format = GL_RGBA8;
        info.sampleCount = 1;
        info.width = w;
        info.height = h;
        info.faceCount = 1;
        info.arraySize = 1;
        info.mipCount = 1;
        XR_CHECK(xrCreateSwapchain(session_, &info, &c.chain[eye]));
        uint32_t n = 0;
        XR_CHECK(xrEnumerateSwapchainImages(c.chain[eye], 0, &n, nullptr));
        std::vector<XrSwapchainImageOpenGLESKHR> images(n, {XR_TYPE_SWAPCHAIN_IMAGE_OPENGL_ES_KHR});
        XR_CHECK(xrEnumerateSwapchainImages(c.chain[eye], n, &n,
                                            reinterpret_cast<XrSwapchainImageBaseHeader *>(images.data())));
        c.textures[eye].clear();
        for (auto &i : images) c.textures[eye].push_back(i.image);
        c.ptrs[eye] = c.textures[eye].data();
    }
    c.width = w;
    c.height = h;
    LOGI("swapchains: %ux%u per eye, %zu images", w, h, c.textures[0].size());
    return true;
}

void Client::destroy_chains(EyeChains &c) {
    for (int eye = 0; eye < 2; ++eye) {
        if (c.chain[eye] != XR_NULL_HANDLE) xrDestroySwapchain(c.chain[eye]);
        c.chain[eye] = XR_NULL_HANDLE;
        c.textures[eye].clear();
        c.ptrs[eye] = nullptr;
    }
    c.width = c.height = 0;
}

bool Client::poll_xr() {
    XrEventDataBuffer e{XR_TYPE_EVENT_DATA_BUFFER};
    while (xrPollEvent(instance_, &e) == XR_SUCCESS) {
        if (e.type == XR_TYPE_EVENT_DATA_SESSION_STATE_CHANGED) {
            auto *s = reinterpret_cast<XrEventDataSessionStateChanged *>(&e);
            state_ = s->state;
            LOGI("session state %d", static_cast<int>(state_));
            if (state_ == XR_SESSION_STATE_READY) {
                XrSessionBeginInfo begin{XR_TYPE_SESSION_BEGIN_INFO};
                begin.primaryViewConfigurationType = XR_VIEW_CONFIGURATION_TYPE_PRIMARY_STEREO;
                if (XR_SUCCEEDED(xrBeginSession(session_, &begin))) running_ = true;
            } else if (state_ == XR_SESSION_STATE_STOPPING) {
                xrEndSession(session_);
                running_ = false;
            } else if (state_ == XR_SESSION_STATE_EXITING || state_ == XR_SESSION_STATE_LOSS_PENDING) {
                exit_ = true;
            }
        } else if (e.type == XR_TYPE_EVENT_DATA_INSTANCE_LOSS_PENDING) {
            exit_ = true;
        }
        e = {XR_TYPE_EVENT_DATA_BUFFER};
    }
    return !exit_;
}

void Client::update_hud() {
    std::string status;
    {
        std::lock_guard<std::mutex> lock(g_text_mutex);
        status = g_status;
        g_status_changed = false;
    }
    std::vector<char> buf(alvr_hud_message(nullptr) + 1, 0);
    alvr_hud_message(buf.data());
    std::string text = status.empty() ? std::string(buf.data()) : status + "\n\n" + buf.data();
    alvr_update_hud_message_opengl(text.c_str());
}

void Client::poll_alvr() {
    bool hud = false;
    {
        std::lock_guard<std::mutex> lock(g_text_mutex);
        hud = g_status_changed;
    }
    AlvrEvent e{};
    while (alvr_poll_event(&e)) {
        switch (e.tag) {
            case ALVR_EVENT_HUD_MESSAGE_UPDATED:
                hud = true;
                break;
            case ALVR_EVENT_STREAMING_STARTED: {
                stream_w_ = e.STREAMING_STARTED.view_width;
                stream_h_ = e.STREAMING_STARTED.view_height;
                foveation_on_ = e.STREAMING_STARTED.enable_foveated_encoding;
                foveation_ = e.STREAMING_STARTED.foveated_encoding;
                LOGI("streaming started: %ux%u per eye, refresh hint %.1f, foveation %d", stream_w_, stream_h_,
                     e.STREAMING_STARTED.refresh_rate_hint, foveation_on_);
                if (stream_.width != stream_w_ || stream_.height != stream_h_) {
                    destroy_chains(stream_);
                    if (!make_chains(stream_, stream_w_, stream_h_)) break;
                }
                AlvrStreamConfig sc{};
                sc.view_resolution_width = stream_w_;
                sc.view_resolution_height = stream_h_;
                sc.swapchain_textures = stream_.ptrs;
                sc.swapchain_length = static_cast<uint32_t>(stream_.textures[0].size());
                sc.enable_foveation = foveation_on_;
                sc.foveated_encoding = foveation_;
                sc.enable_upscaling = false;
                alvr_start_stream_opengl(sc);
                streaming_ = true;
                stream_ready_ = true;
                have_meta_ = false;
                views_sent_ = false;
                // Both hands are Quest Touch controllers to SteamVR, as on a phone: one message with both hands' inputs.
                if (has_hands_) {
                    const uint64_t profile = alvr_path_string_to_id("/interaction_profiles/oculus/touch_controller");
                    alvr_send_active_interaction_profile(g_hand_ids[0].device, profile, g_profile_inputs,
                                                         static_cast<uint64_t>(g_profile_count));
                    pinch_sent_[0] = pinch_sent_[1] = false;
                }
                g_state = 2;
                break;
            }
            case ALVR_EVENT_STREAMING_STOPPED:
                LOGI("streaming stopped");
                streaming_ = false;
                have_meta_ = false;
                if (decoder_made_) alvr_destroy_decoder();
                decoder_made_ = false;
                g_state = 1;
                break;
            case ALVR_EVENT_DECODER_CONFIG:
                // Every DecoderConfig after the first is ignored until the next connection (ALVR).
                if (!decoder_made_) {
                    const uint64_t size = alvr_get_decoder_config(nullptr);
                    std::vector<char> config(size);
                    if (size > 0) alvr_get_decoder_config(config.data());
                    AlvrMediacodecOption options[2];
                    options[0].key = "operating-rate";
                    options[0].ty = ALVR_MEDIACODEC_PROP_TYPE_INT32;
                    options[0].value.int32 = 120;
                    options[1].key = "priority";
                    options[1].ty = ALVR_MEDIACODEC_PROP_TYPE_INT32;
                    options[1].value.int32 = 0;
                    AlvrDecoderConfig dc{};
                    dc.codec = e.DECODER_CONFIG.codec;
                    dc.force_software_decoder = false;
                    dc.max_buffering_frames = 2.0f;
                    dc.buffering_history_weight = 0.9f;
                    dc.options = options;
                    dc.options_count = 2;
                    dc.config_buffer = reinterpret_cast<const uint8_t *>(config.data());
                    dc.config_buffer_size = size;
                    alvr_create_decoder(dc);
                    decoder_made_ = true;
                    LOGI("decoder: codec %d, %llu config bytes", static_cast<int>(e.DECODER_CONFIG.codec),
                         static_cast<unsigned long long>(size));
                }
                break;
            default:
                break;
        }
    }
    if (hud) update_hud();
}

void Client::start_hands() {
    if (!has_hands_) {
        LOGI("hands: %s", g_hands_allowed ? "the runtime has no hand tracking" : "not allowed");
        return;
    }
    xrGetInstanceProcAddr(instance_, "xrCreateHandTrackerEXT", reinterpret_cast<PFN_xrVoidFunction *>(&create_hand_));
    xrGetInstanceProcAddr(instance_, "xrDestroyHandTrackerEXT", reinterpret_cast<PFN_xrVoidFunction *>(&destroy_hand_));
    xrGetInstanceProcAddr(instance_, "xrLocateHandJointsEXT", reinterpret_cast<PFN_xrVoidFunction *>(&locate_hand_));
    if (!create_hand_ || !destroy_hand_ || !locate_hand_) return;
    for (int h = 0; h < 2; ++h) {
        XrHandTrackerCreateInfoEXT info{XR_TYPE_HAND_TRACKER_CREATE_INFO_EXT};
        info.hand = h == 0 ? XR_HAND_LEFT_EXT : XR_HAND_RIGHT_EXT;
        info.handJointSet = XR_HAND_JOINT_SET_DEFAULT_EXT;
        const XrResult r = create_hand_(session_, &info, &hand_[h]);
        if (XR_FAILED(r)) {
            LOGW("hands: no %s hand tracker (%d)", h == 0 ? "left" : "right", static_cast<int>(r));
            hand_[h] = XR_NULL_HANDLE;
        }
    }
    LOGI("hands: tracked by the runtime%s", has_aim_ ? ", aimed and pinched by its own hand aim" : "");
}

/**
 * Both hands at [t]: each tracked hand's 26 joints into [joints] and its controller into [motions] (ALVR's Quest
 * controller, held where the runtime's hand aim points), its pinch sent as the trigger. Returns how many motions.
 */
int Client::locate_hands(XrTime t, AlvrDeviceMotion *motions, AlvrPose (*joints)[26]) {
    int n = 0;
    for (int h = 0; h < 2; ++h) {
        bool seen = false;
        if (hand_[h] != XR_NULL_HANDLE) {
            XrHandJointLocationEXT loc[XR_HAND_JOINT_COUNT_EXT];
            XrHandJointLocationsEXT locations{XR_TYPE_HAND_JOINT_LOCATIONS_EXT};
            locations.jointCount = XR_HAND_JOINT_COUNT_EXT;
            locations.jointLocations = loc;
            XrHandTrackingAimStateFB aim{XR_TYPE_HAND_TRACKING_AIM_STATE_FB};
            if (has_aim_) locations.next = &aim;
            XrHandJointsLocateInfoEXT info{XR_TYPE_HAND_JOINTS_LOCATE_INFO_EXT};
            info.baseSpace = world_;
            info.time = t;
            if (XR_SUCCEEDED(locate_hand_(hand_[h], &info, &locations)) && locations.isActive &&
                (loc[XR_HAND_JOINT_PALM_EXT].locationFlags & XR_SPACE_LOCATION_POSITION_VALID_BIT)) {
                seen = true;
                for (int j = 0; j < XR_HAND_JOINT_COUNT_EXT; ++j) {
                    joints[h][j].orientation = quat(loc[j].pose.orientation);
                    joints[h][j].position[0] = loc[j].pose.position.x;
                    joints[h][j].position[1] = loc[j].pose.position.y + height_offset_;
                    joints[h][j].position[2] = loc[j].pose.position.z;
                }
                // The controller: as on a phone (PcVrRenderer.trackedHands), turned back by SteamVR's laser tilt
                // on the Quest controller (30 degrees) and moved back by ALVR's 11 cm forward offset, so its laser
                // runs along the aim from the hand.
                XrPosef p = loc[XR_HAND_JOINT_PALM_EXT].pose;
                bool pinched = false;
                if (has_aim_ && (aim.status & XR_HAND_TRACKING_AIM_VALID_BIT_FB)) {
                    p = aim.aimPose;
                    pinched = (aim.status & XR_HAND_TRACKING_AIM_INDEX_PINCHING_BIT_FB) != 0;
                }
                const float half = 0.5f * 30.0f * 3.14159265f / 180.0f;
                const XrQuaternionf tilt{std::sin(half), 0.0f, 0.0f, std::cos(half)};
                const XrQuaternionf look = mul(p.orientation, tilt);
                const XrVector3f back = rotate(look, XrVector3f{0.0f, 0.0f, -0.11f});
                AlvrDeviceMotion &m = motions[n++];
                m = AlvrDeviceMotion{};
                m.device_id = g_hand_ids[h].device;
                m.pose.orientation = quat(look);
                m.pose.position[0] = p.position.x - back.x;
                m.pose.position[1] = p.position.y - back.y + height_offset_;
                m.pose.position[2] = p.position.z - back.z;
                if (streaming_ && pinched != pinch_sent_[h]) {
                    AlvrButtonValue v{};
                    v.tag = ALVR_BUTTON_VALUE_SCALAR;
                    v.scalar = pinched ? 1.0f : 0.0f;
                    alvr_send_button(g_hand_ids[h].trigger_value, v);
                    AlvrButtonValue b{};
                    b.tag = ALVR_BUTTON_VALUE_BINARY;
                    b.binary = pinched;
                    alvr_send_button(g_hand_ids[h].trigger_touch, b);
                    pinch_sent_[h] = pinched;
                    LOGI("hands: %s pinch %s", h == 0 ? "left" : "right", pinched ? "down" : "up");
                }
            }
        }
        if (seen != hand_seen_[h]) {
            LOGI("hands: %s hand %s", h == 0 ? "left" : "right", seen ? "seen" : "lost");
            hand_seen_[h] = seen;
        }
        // A hand lost mid-pinch lets go of the trigger.
        if (!seen && pinch_sent_[h] && streaming_) {
            AlvrButtonValue v{};
            v.tag = ALVR_BUTTON_VALUE_SCALAR;
            v.scalar = 0.0f;
            alvr_send_button(g_hand_ids[h].trigger_value, v);
            AlvrButtonValue b{};
            b.tag = ALVR_BUTTON_VALUE_BINARY;
            b.binary = false;
            alvr_send_button(g_hand_ids[h].trigger_touch, b);
            pinch_sent_[h] = false;
        }
    }
    return n;
}

void Client::send_tracking() {
    if (!running_) return;
    const XrTime t_now = now();
    int64_t ahead = static_cast<int64_t>(alvr_get_total_prediction_offset_ns());
    if (ahead <= 0 || ahead > 150000000LL) ahead = 60000000LL;
    const XrTime target = t_now + ahead;

    XrSpaceVelocity velocity{XR_TYPE_SPACE_VELOCITY};
    XrSpaceLocation head{XR_TYPE_SPACE_LOCATION};
    head.next = &velocity;
    if (XR_FAILED(xrLocateSpace(head_, world_, target, &head))) return;
    if ((head.locationFlags & XR_SPACE_LOCATION_ORIENTATION_VALID_BIT) == 0) return;
    head_flags_ = head.locationFlags;
    head_pos_ = head.pose.position;

    AlvrDeviceMotion m{};
    m.device_id = head_id_;
    m.pose.orientation = quat(head.pose.orientation);
    m.pose.position[0] = head.pose.position.x;
    m.pose.position[1] = head.pose.position.y + height_offset_;
    m.pose.position[2] = head.pose.position.z;
    if (velocity.velocityFlags & XR_SPACE_VELOCITY_ANGULAR_VALID_BIT) {
        m.angular_velocity[0] = velocity.angularVelocity.x;
        m.angular_velocity[1] = velocity.angularVelocity.y;
        m.angular_velocity[2] = velocity.angularVelocity.z;
    }
    if (velocity.velocityFlags & XR_SPACE_VELOCITY_LINEAR_VALID_BIT) {
        m.linear_velocity[0] = velocity.linearVelocity.x;
        m.linear_velocity[1] = velocity.linearVelocity.y;
        m.linear_velocity[2] = velocity.linearVelocity.z;
    }

    // Each eye's view in the head's frame: sent when it changes (IPD, or a runtime that moves its views).
    XrViewLocateInfo li{XR_TYPE_VIEW_LOCATE_INFO};
    li.viewConfigurationType = XR_VIEW_CONFIGURATION_TYPE_PRIMARY_STEREO;
    li.displayTime = target;
    li.space = head_;
    XrViewState vs{XR_TYPE_VIEW_STATE};
    XrView views[2] = {{XR_TYPE_VIEW}, {XR_TYPE_VIEW}};
    uint32_t n = 0;
    if (XR_SUCCEEDED(xrLocateViews(session_, &li, &vs, 2, &n, views)) && n == 2 &&
        (vs.viewStateFlags & XR_VIEW_STATE_ORIENTATION_VALID_BIT)) {
        AlvrViewParams v[2];
        bool changed = !views_sent_;
        for (int eye = 0; eye < 2; ++eye) {
            v[eye].pose.orientation = quat(views[eye].pose.orientation);
            v[eye].pose.position[0] = views[eye].pose.position.x;
            v[eye].pose.position[1] = views[eye].pose.position.y;
            v[eye].pose.position[2] = views[eye].pose.position.z;
            v[eye].fov = fov(views[eye].fov);
            const float *a = reinterpret_cast<const float *>(&v[eye]);
            const float *b = reinterpret_cast<const float *>(&sent_views_[eye]);
            for (size_t k = 0; k < sizeof(AlvrViewParams) / sizeof(float); ++k)
                if (std::fabs(a[k] - b[k]) > 1e-4f) changed = true;
        }
        if (changed) {
            alvr_send_view_params(v);
            memcpy(sent_views_, v, sizeof(v));
            views_sent_ = true;
            LOGI("views sent: IPD %.1f mm, left eye %.1f to %.1f degrees across, %.1f to %.1f up and down",
                 (v[1].pose.position[0] - v[0].pose.position[0]) * 1000.0f, v[0].fov.left * 57.2958f,
                 v[0].fov.right * 57.2958f, v[0].fov.down * 57.2958f, v[0].fov.up * 57.2958f);
        }
    }
    AlvrDeviceMotion motions[3];
    motions[0] = m;
    static AlvrPose joints[2][26];
    const int hands = locate_hands(target, motions + 1, joints);
    const AlvrPose *skeletons[2] = {hand_seen_[0] ? joints[0] : nullptr, hand_seen_[1] ? joints[1] : nullptr};
    const bool any = hand_seen_[0] || hand_seen_[1];
    alvr_send_tracking(static_cast<uint64_t>(target), motions, 1 + hands, any ? skeletons : nullptr, nullptr);
}

void Client::draw_lobby(const XrView *views, XrCompositionLayerProjectionView *out) {
    uint32_t idx[2] = {0, 0};
    for (int eye = 0; eye < 2; ++eye) {
        XrSwapchainImageAcquireInfo ai{XR_TYPE_SWAPCHAIN_IMAGE_ACQUIRE_INFO};
        xrAcquireSwapchainImage(lobby_.chain[eye], &ai, &idx[eye]);
        XrSwapchainImageWaitInfo wi{XR_TYPE_SWAPCHAIN_IMAGE_WAIT_INFO};
        wi.timeout = XR_INFINITE_DURATION;
        xrWaitSwapchainImage(lobby_.chain[eye], &wi);
    }
    AlvrLobbyViewParams v[2];
    for (int eye = 0; eye < 2; ++eye) {
        v[eye].swapchain_index = idx[eye];
        v[eye].view_params.pose.orientation = quat(views[eye].pose.orientation);
        v[eye].view_params.pose.position[0] = views[eye].pose.position.x;
        v[eye].view_params.pose.position[1] = views[eye].pose.position.y + height_offset_;
        v[eye].view_params.pose.position[2] = views[eye].pose.position.z;
        v[eye].view_params.fov = fov(views[eye].fov);
    }
    alvr_render_lobby_opengl(v, true);
    bind();
    for (int eye = 0; eye < 2; ++eye) {
        XrSwapchainImageReleaseInfo ri{XR_TYPE_SWAPCHAIN_IMAGE_RELEASE_INFO};
        xrReleaseSwapchainImage(lobby_.chain[eye], &ri);
        out[eye] = {XR_TYPE_COMPOSITION_LAYER_PROJECTION_VIEW};
        out[eye].pose = views[eye].pose;
        out[eye].fov = views[eye].fov;
        out[eye].subImage.swapchain = lobby_.chain[eye];
        out[eye].subImage.imageRect.extent = {static_cast<int32_t>(lobby_.width), static_cast<int32_t>(lobby_.height)};
    }
}

bool Client::draw_stream(XrTime display_time, XrCompositionLayerProjectionView *out) {
    // The newest decoded frame, waiting up to half a frame for one.
    uint64_t ts = 0;
    void *buffer = nullptr;
    const XrTime deadline = now() + static_cast<XrTime>(500000000.0f / refresh_);
    while (!alvr_get_frame(&ts, &buffer)) {
        if (now() >= deadline) {
            buffer = nullptr;
            break;
        }
        usleep(500);
    }
    if (buffer != nullptr) {
        AlvrVideoFrameMetadata m{};
        if (alvr_report_compositor_start(ts, &m)) {
            meta_ = m;
            have_meta_ = true;
        }
        ++new_frames_;
    }
    // Nothing to show before the first frame's pose: the lobby stays.
    if (!have_meta_) return false;

    uint32_t idx[2] = {0, 0};
    for (int eye = 0; eye < 2; ++eye) {
        XrSwapchainImageAcquireInfo ai{XR_TYPE_SWAPCHAIN_IMAGE_ACQUIRE_INFO};
        xrAcquireSwapchainImage(stream_.chain[eye], &ai, &idx[eye]);
        XrSwapchainImageWaitInfo wi{XR_TYPE_SWAPCHAIN_IMAGE_WAIT_INFO};
        wi.timeout = XR_INFINITE_DURATION;
        xrWaitSwapchainImage(stream_.chain[eye], &wi);
    }
    // Drawn as the PC drew it; the runtime turns it to the head now from the pose each view carries.
    AlvrStreamViewParams v[2];
    for (int eye = 0; eye < 2; ++eye) {
        v[eye].swapchain_index = idx[eye];
        v[eye].reprojection_rotation = AlvrQuat{0, 0, 0, 1};
        v[eye].fov = meta_.view_params[eye].fov;
    }
    // With no new frame, ALVR draws its last one again.
    alvr_render_stream_opengl(buffer, v, nullptr);
    bind();
    for (int eye = 0; eye < 2; ++eye) {
        XrSwapchainImageReleaseInfo ri{XR_TYPE_SWAPCHAIN_IMAGE_RELEASE_INFO};
        xrReleaseSwapchainImage(stream_.chain[eye], &ri);
        const AlvrPose &p = meta_.view_params[eye].pose;
        out[eye] = {XR_TYPE_COMPOSITION_LAYER_PROJECTION_VIEW};
        out[eye].pose.orientation = xr_quat(p.orientation);
        out[eye].pose.position = {p.position[0], p.position[1] - height_offset_, p.position[2]};
        out[eye].fov = xr_fov(meta_.view_params[eye].fov);
        out[eye].subImage.swapchain = stream_.chain[eye];
        out[eye].subImage.imageRect.extent = {static_cast<int32_t>(stream_.width), static_cast<int32_t>(stream_.height)};
    }
    if (buffer != nullptr) {
        const XrTime t = now();
        alvr_report_submit(ts, display_time > t ? static_cast<uint64_t>(display_time - t) : 0);
    }
    return true;
}

void Client::frame() {
    XrFrameWaitInfo wi{XR_TYPE_FRAME_WAIT_INFO};
    XrFrameState fs{XR_TYPE_FRAME_STATE};
    if (XR_FAILED(xrWaitFrame(session_, &wi, &fs))) return;
    XrFrameBeginInfo bi{XR_TYPE_FRAME_BEGIN_INFO};
    bind();
    if (XR_FAILED(xrBeginFrame(session_, &bi))) return;

    send_tracking();

    XrCompositionLayerProjectionView pv[2];
    XrCompositionLayerProjection layer{XR_TYPE_COMPOSITION_LAYER_PROJECTION};
    const XrCompositionLayerBaseHeader *layers[1] = {reinterpret_cast<XrCompositionLayerBaseHeader *>(&layer)};
    bool drawn = false;
    if (fs.shouldRender) {
        if (streaming_ && stream_ready_) drawn = draw_stream(fs.predictedDisplayTime, pv);
        if (!drawn) {
            XrViewLocateInfo li{XR_TYPE_VIEW_LOCATE_INFO};
            li.viewConfigurationType = XR_VIEW_CONFIGURATION_TYPE_PRIMARY_STEREO;
            li.displayTime = fs.predictedDisplayTime;
            li.space = world_;
            XrViewState vs{XR_TYPE_VIEW_STATE};
            XrView views[2] = {{XR_TYPE_VIEW}, {XR_TYPE_VIEW}};
            uint32_t n = 0;
            if (XR_SUCCEEDED(xrLocateViews(session_, &li, &vs, 2, &n, views)) && n == 2 &&
                (vs.viewStateFlags & XR_VIEW_STATE_ORIENTATION_VALID_BIT)) {
                draw_lobby(views, pv);
                drawn = true;
            }
        }
    }
    layer.space = world_;
    layer.viewCount = 2;
    layer.views = pv;
    XrFrameEndInfo ei{XR_TYPE_FRAME_END_INFO};
    ei.displayTime = fs.predictedDisplayTime;
    ei.environmentBlendMode = XR_ENVIRONMENT_BLEND_MODE_OPAQUE;
    ei.layerCount = drawn ? 1 : 0;
    ei.layers = drawn ? layers : nullptr;
    xrEndFrame(session_, &ei);

    ++frames_;
    const XrTime t = now();
    if (stats_since_ == 0) stats_since_ = t;
    if (t - stats_since_ >= 5000000000LL) {
        const double s = static_cast<double>(t - stats_since_) / 1e9;
        LOGI("%.1f frames a second shown, %.1f new from the PC, %s, %.0f ms predicted; head at %.2f %.2f %.2f m (%s)",
             frames_ / s, new_frames_ / s, streaming_ ? "streaming" : "lobby", alvr_get_total_prediction_offset_ns() / 1e6,
             head_pos_.x, head_pos_.y, head_pos_.z,
             (head_flags_ & XR_SPACE_LOCATION_POSITION_TRACKED_BIT) ? "position tracked"
             : (head_flags_ & XR_SPACE_LOCATION_POSITION_VALID_BIT) ? "position valid, not tracked" : "no position");
        frames_ = new_frames_ = 0;
        stats_since_ = t;
    }
}

bool Client::run() {
    if (!start_xr()) return false;
    // As ALVR's own client: the session first (on ALVR's drawing context), then ALVR, told the display's rate.
    if (!start_session()) return false;
    if (!start_alvr()) return false;
    alvr_resume_opengl(view_w_, view_h_, lobby_.ptrs, static_cast<uint32_t>(lobby_.textures[0].size()));
    start_hands();
    g_state = 1;
    update_hud();
    while (!g_quit && poll_xr()) {
        poll_alvr();
        if (!running_) {
            usleep(10000);
            continue;
        }
        frame();
    }
    LOGI("PC VR loop ends (%s)", g_quit ? "closed" : "the session ended");
    return true;
}

void Client::cleanup() {
    if (decoder_made_) alvr_destroy_decoder();
    decoder_made_ = false;
    for (auto &h : hand_)
        if (h != XR_NULL_HANDLE && destroy_hand_ != nullptr) destroy_hand_(h);
    destroy_chains(stream_);
    destroy_chains(lobby_);
    if (head_ != XR_NULL_HANDLE) xrDestroySpace(head_);
    if (world_ != XR_NULL_HANDLE) xrDestroySpace(world_);
    if (session_ != XR_NULL_HANDLE) {
        if (running_) xrEndSession(session_);
        xrDestroySession(session_);
    }
    if (gl_up_) {
        alvr_pause_opengl();
        alvr_destroy_opengl();
    }
    if (instance_ != XR_NULL_HANDLE) xrDestroyInstance(instance_);
    if (alvr_up_) {
        alvr_pause();
        alvr_destroy();
    }
    LOGI("PC VR stopped");
}

void thread_main() {
    JNIEnv *env = nullptr;
    g_vm->AttachCurrentThread(&env, nullptr);
    {
        Client client;
        const bool ok = client.run();
        client.cleanup();
        g_state = ok ? 3 : 4;
    }
    g_vm->DetachCurrentThread();
}

}  // namespace

extern "C" {

JNIEXPORT jint JNI_OnLoad(JavaVM *vm, void *) {
    g_vm = vm;
    return JNI_VERSION_1_6;
}

/**
 * Starts PC VR in its own OpenXR session, on a thread of its own. [activity] must stay alive until [nativeStop].
 * [hands]: Android allowed hand tracking.
 */
JNIEXPORT void JNICALL Java_com_hayeco_flipspaces_pcvr_PcVrXr_nativeStart(JNIEnv *env, jclass, jobject activity,
                                                                         jboolean hands, jint space) {
    if (g_thread.joinable()) return;
    g_hands_allowed = hands;
    g_space_choice = space;
    g_activity = env->NewGlobalRef(activity);
    g_quit = false;
    g_state = 0;
    {
        std::lock_guard<std::mutex> lock(g_text_mutex);
        g_error.clear();
        g_hostname.clear();
    }
    g_thread = std::thread(thread_main);
}

JNIEXPORT void JNICALL Java_com_hayeco_flipspaces_pcvr_PcVrXr_nativeStop(JNIEnv *env, jclass) {
    g_quit = true;
    if (g_thread.joinable()) g_thread.join();
    if (g_activity != nullptr) {
        env->DeleteGlobalRef(g_activity);
        g_activity = nullptr;
    }
}

/** 0 starting, 1 lobby, 2 streaming, 3 ended, 4 failed ([nativeError] says why). */
JNIEXPORT jint JNICALL Java_com_hayeco_flipspaces_pcvr_PcVrXr_nativeState(JNIEnv *, jclass) { return g_state.load(); }

JNIEXPORT jstring JNICALL Java_com_hayeco_flipspaces_pcvr_PcVrXr_nativeError(JNIEnv *env, jclass) {
    std::lock_guard<std::mutex> lock(g_text_mutex);
    return env->NewStringUTF(g_error.c_str());
}

/** The name the PC's ALVR knows this device by; empty until ALVR has started. */
JNIEXPORT jstring JNICALL Java_com_hayeco_flipspaces_pcvr_PcVrXr_nativeHostname(JNIEnv *env, jclass) {
    std::lock_guard<std::mutex> lock(g_text_mutex);
    return env->NewStringUTF(g_hostname.c_str());
}

/** A line shown above ALVR's own text in its lobby (what the PC helper is doing); empty for none. */
JNIEXPORT void JNICALL Java_com_hayeco_flipspaces_pcvr_PcVrXr_nativeSetStatus(JNIEnv *env, jclass, jstring text) {
    const char *s = env->GetStringUTFChars(text, nullptr);
    std::lock_guard<std::mutex> lock(g_text_mutex);
    g_status = s;
    g_status_changed = true;
    env->ReleaseStringUTFChars(text, s);
}

}  // extern "C"
