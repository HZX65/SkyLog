# Rust native helper

`skylog-native` is a small JNI library used by the **Root** capture path. After an
`iptables REDIRECT`, Java no longer knows the original destination of the accepted socket;
the library calls `getsockopt(SO_ORIGINAL_DST)` and returns `ip:port`.

It is built only for `arm64-v8a` and `armeabi-v7a`, matching the app's supported ABIs.

```bash
rust/skylog-native/build-android.sh
```

Outputs:

- `app/src/main/jniLibs/arm64-v8a/libskylog_native.so`
- `app/src/main/jniLibs/armeabi-v7a/libskylog_native.so`

The no-root VPN path does not need this library; Kotlin falls back to SNI/Host when it is
missing or when the socket was not redirected.
