package com.sky.log.ipc;

import com.sky.log.ipc.ISkyLogCallback;

interface ISkyLogService {
    void destroy() = 16777114; // Reserved Shizuku UserService destroy transaction.
    void startLog(in String[] command, ISkyLogCallback callback) = 1;
    void stopLog() = 2;
    String exec(String command) = 3;
    int getServerUid() = 4;
}
