#pragma once
#include <cmath>
#include <stdint.h>

namespace miuihome {
struct SidebarGesture {
    bool down = false, owned = false, visible = false, right = false, canceled = false;
    uint64_t generation = 0, lastTime = 0, pauseTime = 0, outwardTime = 0;
    float x = 0, y = 0, downX = 0, lastX = 0, width = 0, density = 1;

    void begin(uint64_t id, float px, float py, uint64_t now) {
        *this = {};
        down = true;
        generation = id;
        x = downX = lastX = px;
        y = py;
        lastTime = now;
    }
    void take(float screenWidth, float scale) {
        width = screenWidth;
        density = scale;
        right = downX > width / 2;
        owned = visible = true;
    }
    // 返回 1 展开、-1 收起、0 保持。同一指针可多次经过这两个状态。
    int move(float px, float py, uint64_t now) {
        float speed = std::fabs(px - lastX) / float(now > lastTime ? now - lastTime : 1);
        x = lastX = px;
        y = py;
        lastTime = now;
        if (!down || !owned || canceled) return 0;
        float distance = right ? width - x : x;
        if (visible && distance <= 9 * density) {
            visible = false;
            pauseTime = outwardTime = 0;
            return -1;
        }
        if (!visible) {
            if (distance < 88 * density) {
                pauseTime = outwardTime = 0;
            } else {
                if (!outwardTime) outwardTime = now;
                if (speed < 0.1f) {
                    if (!pauseTime) pauseTime = now;
                } else pauseTime = 0;
                return tick(now);
            }
        }
        return 0;
    }
    int tick(uint64_t now) {
        if (down && owned && !visible && !canceled && outwardTime &&
            ((pauseTime && now >= pauseTime + 50) || now >= outwardTime + 600)) {
            visible = true;
            return 1;
        }
        return 0;
    }
};
}
