#include "sidebar_gesture.h"
#include "sidebar_state.h"
#include "resolver_elf.h"
#include "lsposed_hook_backend.h"
#include <android/binder_ibinder.h>
#include <android/binder_parcel.h>
#include <android/binder_status.h>
#include <android/log.h>
#include <atomic>
#include <dlfcn.h>
#include <mutex>
#include <poll.h>
#include <pthread.h>
#include <sys/eventfd.h>
#include <time.h>
#include <unistd.h>

namespace miuihome {
namespace {
constexpr char kTag[] = "MyInjectorSidebar";
constexpr uint32_t kTransaction = 0x4d4901;
constexpr int32_t kProtocol = 2, kReply = 0x4d495347;
enum Action { Ping = 0, Show = 1, Move = 2, Hide = 3, Up = 4, Cancel = 5 };
struct Frame {
    int32_t action = 0;
    int64_t generation = 0;
    float x = 0, y = 0;
    int32_t right = 0;
};
std::mutex stateLock, queueLock, binderLock;
SidebarGesture gesture;
bool eligible = false;
void *window = nullptr, *lastEvent = nullptr;
Frame frames[64];
unsigned head = 0, count = 0;
int notifyFd = -1;
AIBinder *sidebarBinder = nullptr;
std::atomic<int64_t> readyGeneration{0};
std::atomic<float> screenWidth{0}, screenDensity{0};
std::atomic<uint64_t> suppressUntil{0};
std::atomic<bool> owned{false};
uintptr_t canShowAddress = 0;
uint64_t generation = 0;
uintptr_t (*originalMotion)(void *, void *) = nullptr;
void (*originalVsync)(void *) = nullptr;
uintptr_t (*originalEnabled)(void *) = nullptr;
uintptr_t (*originalDelegateBack)() = nullptr;
uintptr_t (*originalHide)(void *) = nullptr;
uintptr_t (*originalHideAnim)(void *, int32_t) = nullptr;
uintptr_t (*originalShow)(void *, int32_t, int32_t, int32_t, int32_t, int32_t) = nullptr;
uintptr_t (*needSidebar)(void *) = nullptr;
int32_t (*readAction)() = nullptr;
int32_t (*eventAction)(void *) = nullptr;
float (*eventX)(void *, int32_t) = nullptr;
float (*eventY)(void *, int32_t) = nullptr;
void *(*cloneEvent)(void *) = nullptr;
void (*setAction)(void *, int32_t) = nullptr;
uintptr_t (*dropEvent)(void *) = nullptr;
// 该库只在 HYOS 中使用，动态加载 Binder NDK，保持模块的 Android 26 最低版本。
struct BinderApi {
    void (*incStrong)(AIBinder *);
    void (*decStrong)(AIBinder *);
    binder_status_t (*prepare)(AIBinder *, AParcel **);
    binder_status_t (*transact)(AIBinder *, transaction_code_t, AParcel **, AParcel **, binder_flags_t);
    void (*deleteParcel)(AParcel *);
    binder_status_t (*writeInt)(AParcel *, int32_t);
    binder_status_t (*writeLong)(AParcel *, int64_t);
    binder_status_t (*writeFloat)(AParcel *, float);
    binder_status_t (*readStatus)(const AParcel *, AStatus **);
    binder_status_t (*readInt)(const AParcel *, int32_t *);
    binder_status_t (*readFloat)(const AParcel *, float *);
    bool (*isOk)(const AStatus *);
    void (*deleteStatus)(AStatus *);
} ipc{};

uint64_t nowMs() {
    timespec t{};
    clock_gettime(CLOCK_MONOTONIC, &t);
    return uint64_t(t.tv_sec) * 1000 + t.tv_nsec / 1000000;
}
void enqueue(const Frame &frame) {
    {
        std::lock_guard<std::mutex> lock(queueLock);
        // 只合并 MOVE。显示、收起、结束始终按序送达。
        unsigned tail = (head + count) % 64;
        if (frame.action == Move && count &&
            frames[(tail + 63) % 64].action == Move &&
            frames[(tail + 63) % 64].generation == frame.generation) {
            frames[(tail + 63) % 64] = frame;
        } else if (count < 64) {
            frames[tail] = frame;
            ++count;
        } else {
            head = 0;
            count = 1;
            frames[0] = {Cancel, frame.generation};
            readyGeneration.store(0);
        }
    }
    uint64_t one = 1;
    if (notifyFd >= 0) write(notifyFd, &one, sizeof(one));
}
Frame current(int action) {
    return {action, int64_t(gesture.generation), gesture.x, gesture.y, gesture.right ? 1 : 0};
}
void clearClone() {
    if (lastEvent) dropEvent(lastEvent);
    lastEvent = nullptr;
}
bool transact(AIBinder *binder, const Frame &frame) {
    AParcel *in = nullptr, *out = nullptr;
    if (ipc.prepare(binder, &in) != STATUS_OK) return false;
    bool ok = ipc.writeInt(in, kProtocol) == STATUS_OK &&
              ipc.writeInt(in, getpid()) == STATUS_OK &&
              ipc.writeInt(in, frame.action) == STATUS_OK &&
              ipc.writeLong(in, frame.generation) == STATUS_OK &&
              ipc.writeFloat(in, frame.x) == STATUS_OK &&
              ipc.writeFloat(in, frame.y) == STATUS_OK &&
              ipc.writeInt(in, frame.right) == STATUS_OK;
    if (!ok) {
        ipc.deleteParcel(in);
        return false;
    }
    binder_status_t status = ipc.transact(binder, kTransaction, &in, &out,
                                              frame.action == Ping ? 0 : FLAG_ONEWAY);
    if (in) ipc.deleteParcel(in);
    ok = status == STATUS_OK;
    if (ok && frame.action == Ping) {
        AStatus *result = nullptr;
        int32_t magic = 0, enabled = 0;
        float width = 0, density = 0;
        ok = out && ipc.readStatus(out, &result) == STATUS_OK && ipc.isOk(result) &&
             ipc.readInt(out, &magic) == STATUS_OK && magic == kReply &&
             ipc.readInt(out, &enabled) == STATUS_OK &&
             ipc.readFloat(out, &width) == STATUS_OK &&
             ipc.readFloat(out, &density) == STATUS_OK && enabled == 1 &&
             width > 100 && width < 10000 && density >= 1 && density <= 8;
        if (result) ipc.deleteStatus(result);
        if (ok) {
            screenWidth.store(width);
            screenDensity.store(density);
            readyGeneration.store(frame.generation, std::memory_order_release);
        }
    }
    if (out) ipc.deleteParcel(out);
    return ok;
}
void *sender(void *) {
    uint64_t heartbeat = 0;
    while (true) {
        pollfd p{notifyFd, POLLIN, 0};
        poll(&p, 1, owned.load() ? 10 : -1);
        uint64_t n;
        while (read(notifyFd, &n, sizeof(n)) > 0) {}
        {
            std::lock_guard<std::mutex> lock(stateLock);
            if (gesture.down && gesture.owned) {
                uint64_t now = nowMs();
                if (gesture.tick(now) > 0) enqueue(current(Show));
                if (now >= heartbeat + 100) {
                    enqueue(current(Move));
                    heartbeat = now;
                }
            }
        }
        while (true) {
            Frame frame;
            {
                std::lock_guard<std::mutex> lock(queueLock);
                if (!count) break;
                frame = frames[head];
                head = (head + 1) % 64;
                --count;
            }
            AIBinder *binder;
            {
                std::lock_guard<std::mutex> lock(binderLock);
                binder = sidebarBinder;
                if (binder) ipc.incStrong(binder);
            }
            if (!binder) continue;
            if (!transact(binder, frame)) {
                readyGeneration.store(0);
                std::lock_guard<std::mutex> lock(stateLock);
                if (frame.action != Ping && gesture.down && gesture.owned && !gesture.canceled) {
                    gesture.canceled = true;
                    gesture.visible = false;
                    enqueue(current(Cancel));
                }
            }
            ipc.decStrong(binder);
        }
    }
    return nullptr;
}
uintptr_t enabled(void *self) {
    uintptr_t result = originalEnabled(self);
    // self 是原调用仍持有的 trait object。先核对远端代理虚表，再保留 NDK Binder。
    if (result & 1) {
        auto data = static_cast<uintptr_t *>(self);
        if (data[0] && data[1] &&
            reinterpret_cast<uintptr_t *>(data[1])[15] == canShowAddress) {
            auto binder = *reinterpret_cast<AIBinder **>(data[0]);
            bool changed = false;
            {
                std::lock_guard<std::mutex> lock(binderLock);
                if (binder && binder != sidebarBinder) {
                    ipc.incStrong(binder);
                    if (sidebarBinder) ipc.decStrong(sidebarBinder);
                    sidebarBinder = binder;
                    changed = true;
                }
            }
            if (changed) {
                std::lock_guard<std::mutex> lock(stateLock);
                if (gesture.down) enqueue(current(Ping));
            }
        }
    }
    return result;
}
bool suppressStock() { return owned.load() || nowMs() < suppressUntil.load(); }
uintptr_t delegateBack() {
    // 原 CANCEL 仍会判断是否返回。工具箱异步展开，不能靠远端可见状态判断是否接管。
    // 返回 true 让原手势执行 on_back_cancelled，保留原有的返回动画清理。
    return owned.load() ? 1 : originalDelegateBack();
}
uintptr_t hide(void *self) { return suppressStock() ? 0 : originalHide(self); }
uintptr_t hideAnim(void *self, int32_t animation) {
    return suppressStock() ? 0 : originalHideAnim(self, animation);
}
uintptr_t show(void *self, int32_t x, int32_t y, int32_t width, int32_t height, int32_t radius) {
    // 原 CANCEL 在已满足停顿条件时也可能展开。接管后只允许模块命令显示。
    return owned.load() ? 0 : originalShow(self, x, y, width, height, radius);
}
uintptr_t motion(void *self, void *event) {
    int action = eventAction(event);
    float x = eventX(event, 0), y = eventY(event, 0);
    bool allowed = action == 0 && readAction() == 0;
    bool consume = false;
    {
        std::lock_guard<std::mutex> lock(stateLock);
        if (action == 0) {
            if (gesture.down && gesture.owned) enqueue(current(Cancel));
            clearClone();
            gesture.begin(++generation, x, y, nowMs());
            eligible = allowed;
            window = self;
            readyGeneration.store(0);
            owned.store(false);
            enqueue(current(Ping));
        }
        if (window == self && gesture.down) {
            if (gesture.owned) {
                consume = true;
                int change = gesture.move(x, y, nowMs());
                if (action == 1 || action == 3 || action == 5) {
                    if (action == 1 && change) enqueue(current(change > 0 ? Show : Hide));
                    gesture.canceled |= action != 1;
                    enqueue(current(action == 1 && !gesture.canceled ? Up : Cancel));
                    if (action == 1 || action == 3) {
                        gesture.down = false;
                        owned.store(false);
                        suppressUntil.store(nowMs() + 200);
                    }
                } else if (!gesture.canceled) {
                    enqueue(current(change > 0 ? Show : change < 0 ? Hide : Move));
                }
            } else if (action == 0 || action == 2) {
                gesture.x = x;
                gesture.y = y;
                clearClone();
                lastEvent = cloneEvent(event);
            } else {
                gesture.down = false;
                clearClone();
            }
        }
    }
    // UiWindow 回调拥有 event；接管后也必须释放一次，不能把原始指针送到 worker。
    return consume ? dropEvent(event) : originalMotion(self, event);
}
void vsync(void *self) {
    originalVsync(self);
    void *cancel = nullptr, *target = nullptr;
    Frame frame;
    bool show = false;
    {
        std::lock_guard<std::mutex> lock(stateLock);
        if (!gesture.down) return;
        if (gesture.owned) {
            if (gesture.tick(nowMs()) > 0) enqueue(current(Show));
            return;
        }
        if (readyGeneration.load(std::memory_order_acquire) != int64_t(gesture.generation) ||
            !lastEvent || !eligible || !(needSidebar(self) & 1)) return;
        gesture.take(screenWidth.load(), screenDensity.load());
        owned.store(true);
        cancel = lastEvent;
        lastEvent = nullptr;
        target = window;
        frame = current(Show);
        show = true;
    }
    // 用真实 MOVE 的副本走原 CANCEL 清理。之后原窗口继续持有这次物理触摸流。
    if (show) {
        setAction(cancel, 3);
        originalMotion(target, cancel);
        enqueue(frame);
        __android_log_print(ANDROID_LOG_INFO, kTag, "gesture %lld taken, side=%d",
                            static_cast<long long>(frame.generation), frame.right);
    }
}
bool symbol(const resolver::Elf &elf, const resolver::MiniDebug &debug,
            std::initializer_list<const char *> parts, uintptr_t &address) {
    unsigned count = 0;
    for (const auto &s : debug.elf.symbols) {
        if (s.type != STT_FUNC || s.size < 4) continue;
        bool match = true;
        for (auto part : parts) match &= s.name.find(part) != std::string_view::npos;
        if (match && elf.contains(s.rva, s.size, PF_R | PF_X)) {
            address = s.rva;
            ++count;
        }
    }
    return count == 1;
}
}

bool InstallSidebarGesture(const char *path, uintptr_t base, void *handle) {
    void *binder = dlopen("libbinder_ndk.so", RTLD_NOW | RTLD_NOLOAD);
    if (!binder) return false;
#define BINDER_API(field, name) \
    ipc.field = reinterpret_cast<decltype(ipc.field)>(dlsym(binder, name)); \
    if (!ipc.field) return false
    BINDER_API(incStrong, "AIBinder_incStrong");
    BINDER_API(decStrong, "AIBinder_decStrong");
    BINDER_API(prepare, "AIBinder_prepareTransaction");
    BINDER_API(transact, "AIBinder_transact");
    BINDER_API(deleteParcel, "AParcel_delete");
    BINDER_API(writeInt, "AParcel_writeInt32");
    BINDER_API(writeLong, "AParcel_writeInt64");
    BINDER_API(writeFloat, "AParcel_writeFloat");
    BINDER_API(readStatus, "AParcel_readStatusHeader");
    BINDER_API(readInt, "AParcel_readInt32");
    BINDER_API(readFloat, "AParcel_readFloat");
    BINDER_API(isOk, "AStatus_isOk");
    BINDER_API(deleteStatus, "AStatus_delete");
#undef BINDER_API
    resolver::File file;
    resolver::Elf elf;
    resolver::MiniDebug debug;
    ResolverError error;
    if (!file.open(path, error) || !elf.init(file.bytes, error) || !debug.init(elf, error)) return false;
    uintptr_t motionAt = 0, vsyncAt = 0, enabledAt = 0, needAt = 0, actionAt = 0;
    uintptr_t hideAt = 0, hideAnimAt = 0, canAt = 0, showAt = 0, delegateAt = 0;
    if (!symbol(elf, debug, {"gesture_stub_view_window", "UiWindow_MV", "on_window_motion_event"}, motionAt) ||
        !symbol(elf, debug, {"gesture_back_arrow_view", "AndroidView8on_vsync"}, vsyncAt) ||
        !symbol(elf, debug, {"sidebar_evoke_helper", "18is_sidebar_enabled"}, enabledAt) ||
        !symbol(elf, debug, {"gesture_back_arrow_view", "17need_show_sidebar"}, needAt) ||
        !symbol(elf, debug, {"side_slide_hold_config", "18read_from_settings"}, actionAt) ||
        !symbol(elf, debug, {"gesture_input_back_helper", "28try_delegate_back_to_sidebar"}, delegateAt) ||
        !symbol(elf, debug, {"BpSidebarOverlay", "11hideSidebar"}, hideAt) ||
        !symbol(elf, debug, {"BpSidebarOverlay", "19hideSidebarWithAnim"}, hideAnimAt) ||
        !symbol(elf, debug, {"BpSidebarOverlay", "11showSidebar"}, showAt) ||
        !symbol(elf, debug, {"BpSidebarOverlay", "14canShowSidebar"}, canAt)) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "sidebar symbols missing or ambiguous");
        return false;
    }
    // canShowSidebar 从 self 首字段读 SpIBinder；不把未知代理布局交给 NDK。
    bool readsBinder = false;
    for (unsigned i = 0; i < 8; ++i) {
        uint32_t instruction = elf.instruction(canAt + i * 4);
        readsBinder |= (instruction & 0xffffffe0) == 0xf9400000;
    }
    if (!readsBinder) return false;
    needSidebar = reinterpret_cast<decltype(needSidebar)>(base + needAt);
    readAction = reinterpret_cast<decltype(readAction)>(base + actionAt);
    canShowAddress = base + canAt;
    eventAction = reinterpret_cast<decltype(eventAction)>(dlsym(handle, "input_MotionEvent_getActionMasked"));
    eventX = reinterpret_cast<decltype(eventX)>(dlsym(handle, "input_MotionEvent_getRawX"));
    eventY = reinterpret_cast<decltype(eventY)>(dlsym(handle, "input_MotionEvent_getRawY"));
    cloneEvent = reinterpret_cast<decltype(cloneEvent)>(dlsym(handle, "input_MotionEvent_clone"));
    setAction = reinterpret_cast<decltype(setAction)>(dlsym(handle, "input_MotionEvent_setAction"));
    dropEvent = reinterpret_cast<decltype(dropEvent)>(dlsym(handle, "input_MotionEvent_drop"));
    if (!eventAction || !eventX || !eventY || !cloneEvent || !setAction || !dropEvent) return false;
    notifyFd = eventfd(0, EFD_CLOEXEC | EFD_NONBLOCK);
    if (notifyFd < 0) return false;
    struct Hook { uintptr_t rva; void *replacement; void **original; } hooks[] = {
        {delegateAt, reinterpret_cast<void *>(delegateBack), reinterpret_cast<void **>(&originalDelegateBack)},
        {enabledAt, reinterpret_cast<void *>(enabled), reinterpret_cast<void **>(&originalEnabled)},
        {motionAt, reinterpret_cast<void *>(motion), reinterpret_cast<void **>(&originalMotion)},
        {vsyncAt, reinterpret_cast<void *>(vsync), reinterpret_cast<void **>(&originalVsync)},
        {hideAt, reinterpret_cast<void *>(hide), reinterpret_cast<void **>(&originalHide)},
        {hideAnimAt, reinterpret_cast<void *>(hideAnim), reinterpret_cast<void **>(&originalHideAnim)},
        {showAt, reinterpret_cast<void *>(show), reinterpret_cast<void **>(&originalShow)},
    };
    constexpr unsigned hookCount = sizeof(hooks) / sizeof(hooks[0]);
    unsigned installed = 0;
    for (; installed < hookCount; ++installed)
        if (InstallInlineHook(reinterpret_cast<void *>(base + hooks[installed].rva),
                              hooks[installed].replacement, hooks[installed].original) != kHookSuccess) break;
    if (installed != hookCount) {
        while (installed) RemoveInlineHook(reinterpret_cast<void *>(base + hooks[--installed].rva));
        close(notifyFd);
        notifyFd = -1;
        return false;
    }
    pthread_t thread;
    if (pthread_create(&thread, nullptr, sender, nullptr) != 0) {
        for (const auto &h : hooks) RemoveInlineHook(reinterpret_cast<void *>(base + h.rva));
        close(notifyFd);
        notifyFd = -1;
        return false;
    }
    pthread_detach(thread);
    __android_log_print(ANDROID_LOG_INFO, kTag, "sidebar native hooks ready");
    return true;
}
}
