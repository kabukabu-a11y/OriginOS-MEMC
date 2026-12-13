package com.kabukabu.frameinterp;
interface IFiService {
    void configure(String json) = 1;
    String status() = 2;
    String shell(String cmd) = 3;
    void reset() = 4;
    void setMeasure(boolean on) = 5;
    void setForeground(String pkg) = 6;
    void pauseOnce() = 7;
    void cycleMode() = 8;
    void toggleSrOnce() = 9;
    void toggleHzOnce() = 10;
    void remeasureAuto() = 11;
    void setScreenOff(boolean off) = 12;
    void destroy() = 16777114;
}
