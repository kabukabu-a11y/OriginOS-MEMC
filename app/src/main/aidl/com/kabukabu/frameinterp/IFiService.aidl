package com.kabukabu.frameinterp;
interface IFiService {
    void configure(String json);
    String status();
    void destroy() = 16777114;
}
