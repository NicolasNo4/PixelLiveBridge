package com.pixellive.bridge.shizuku;

interface IShizukuShellService {
    String exec(String command) = 1;
    void destroy() = 16777114;
}
