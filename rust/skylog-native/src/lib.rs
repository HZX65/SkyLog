use jni::objects::JClass;
use jni::sys::{jint, jstring};
use jni::JNIEnv;
use std::mem::size_of;
use std::net::{Ipv4Addr, Ipv6Addr};
use std::os::raw::c_void;

const SOL_IP: i32 = 0;
const SO_ORIGINAL_DST: i32 = 80;
const SOL_IPV6: i32 = 41;
const IP6T_SO_ORIGINAL_DST: i32 = 80;
const AF_INET6: u16 = 10;

#[repr(C)]
struct SockaddrIn {
    sin_family: u16,
    sin_port: u16,
    sin_addr: u32,
    sin_zero: [u8; 8],
}

#[repr(C)]
struct SockaddrIn6 {
    sin6_family: u16,
    sin6_port: u16,
    sin6_flowinfo: u32,
    sin6_addr: [u8; 16],
    sin6_scope_id: u32,
}

extern "C" {
    fn getsockopt(
        fd: i32,
        level: i32,
        optname: i32,
        optval: *mut c_void,
        optlen: *mut u32,
    ) -> i32;
}

/// Returns the original destination of an iptables REDIRECT socket as "ip:port".
/// Used by the Root capture mode for TLS connections without SNI and HTTP without Host.
#[no_mangle]
pub extern "system" fn Java_com_sky_log_http_NativeOriginalDst_getOriginalDst(
    mut env: JNIEnv,
    _class: JClass,
    fd: jint,
) -> jstring {
    let mut addr = SockaddrIn {
        sin_family: 0,
        sin_port: 0,
        sin_addr: 0,
        sin_zero: [0; 8],
    };
    let mut length = size_of::<SockaddrIn>() as u32;
    let result = unsafe {
        getsockopt(
            fd,
            SOL_IP,
            SO_ORIGINAL_DST,
            &mut addr as *mut SockaddrIn as *mut c_void,
            &mut length,
        )
    };
    if result == 0 && length >= 8 {
        let ip = Ipv4Addr::from(u32::from_be(addr.sin_addr));
        let port = u16::from_be(addr.sin_port);
        return match env.new_string(format!("{}:{}", ip, port)) {
            Ok(value) => value.into_raw(),
            Err(_) => std::ptr::null_mut(),
        };
    }

    let mut addr6 = SockaddrIn6 {
        sin6_family: 0,
        sin6_port: 0,
        sin6_flowinfo: 0,
        sin6_addr: [0; 16],
        sin6_scope_id: 0,
    };
    let mut length6 = size_of::<SockaddrIn6>() as u32;
    let result6 = unsafe {
        getsockopt(
            fd,
            SOL_IPV6,
            IP6T_SO_ORIGINAL_DST,
            &mut addr6 as *mut SockaddrIn6 as *mut c_void,
            &mut length6,
        )
    };
    if result6 != 0 || length6 < 24 || addr6.sin6_family != AF_INET6 {
        return std::ptr::null_mut();
    }
    let ip = Ipv6Addr::from(addr6.sin6_addr);
    let port = u16::from_be(addr6.sin6_port);
    let text = format!("[{}]:{}", ip, port);
    match env.new_string(text) {
        Ok(value) => value.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}
