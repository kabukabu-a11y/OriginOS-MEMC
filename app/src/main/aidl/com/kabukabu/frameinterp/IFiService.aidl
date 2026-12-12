package com.kabukabu.frameinterp;
interface IFiService {
    void configure(String json) = 1;
    String status() = 2;
    String shell(String cmd) = 3;
    void destroy() = 16777114;
}
