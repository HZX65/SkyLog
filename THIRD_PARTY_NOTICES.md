# Third-party notices

## hev-socks5-tunnel

- Project: https://github.com/heiher/hev-socks5-tunnel
- Copyright (c) 2022 hev
- License: MIT

The bundled `libhev-socks5-tunnel.so` (arm64-v8a and armeabi-v7a) is used as a
TUN-to-SOCKS5 transport so SkyLog can capture HTTP/S metadata without root.

MIT License text:

```
Permission is hereby granted, free of charge, to any person obtaining a copy of
this software and associated documentation files (the "Software"), to deal in
the Software without restriction, including without limitation the rights to
use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of
the Software, and to permit persons to whom the Software is furnished to do so,
subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS
FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR
COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER
IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN
CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
```

## Rust helper dependencies

`rust/skylog-native` uses the `jni` crate (MIT OR Apache-2.0) for the JNI bridge.
The helper is built only for arm64-v8a and armeabi-v7a.
