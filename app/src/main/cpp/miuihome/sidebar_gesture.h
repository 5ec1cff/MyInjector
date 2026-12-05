#pragma once
#include <stdint.h>

namespace miuihome {
// 复用桌面已连接的工具箱 Binder，接收端未确认就绪时保留原手势。
bool InstallSidebarGesture(const char *path, uintptr_t base, void *handle);
}
