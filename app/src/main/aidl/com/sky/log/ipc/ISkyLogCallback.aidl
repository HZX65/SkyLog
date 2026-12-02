package com.sky.log.ipc;

interface ISkyLogCallback {
    oneway void onLines(String lines);
    oneway void onError(String message);
    oneway void onExit(int exitCode);
}
