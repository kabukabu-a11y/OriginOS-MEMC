package com.kabukabu.frameinterp;
interface IFiService {
    void configure(String json) = 1;
    String status() = 2;
    void destroy() = 16777114;
}
