//! Device serial ports (/dev/tty*) for head units whose maker lets apps open them (WP16,
//! experimental). Java has no termios, so the port is opened and set up here: raw mode
//! (cfmakeraw), 8N1, no flow control, the chosen speed, non-blocking. Reads and writes wait in
//! poll() with a timeout, so the Java reader wakes at least every `timeout_ms` and a close
//! never leaves a thread blocked in read(2). Errors are negative errno values; Java turns them
//! into the reason shown (serial_port.java). No IO beyond the fd the caller names.
#![warn(warnings, clippy::all)] // new code is clippy-clean (the crate root allows warnings)

/// Speeds offered (all exist as Bxxx constants on Linux and Android's bionic).
pub const BAUDS: [u32; 11] = [
    1200, 2400, 4800, 9600, 19200, 38400, 57600, 115200, 230400, 460800, 921600,
];

pub fn baud_const(baud: u32) -> Option<libc::speed_t> {
    Some(match baud {
        1200 => libc::B1200,
        2400 => libc::B2400,
        4800 => libc::B4800,
        9600 => libc::B9600,
        19200 => libc::B19200,
        38400 => libc::B38400,
        57600 => libc::B57600,
        115200 => libc::B115200,
        230400 => libc::B230400,
        460800 => libc::B460800,
        921600 => libc::B921600,
        _ => return None,
    })
}

/// Only a /dev/tty* device node, no directory walk, no NUL, bounded length.
pub fn path_ok(path: &str) -> bool {
    path.len() <= 64
        && path.starts_with("/dev/tty")
        && path.len() > "/dev/tty".len()
        && !path.contains("..")
        && path.as_bytes()[5..]
            .iter()
            .all(|b| b.is_ascii_alphanumeric() || b"_-.".contains(b))
}

fn errno() -> i32 {
    std::io::Error::last_os_error()
        .raw_os_error()
        .unwrap_or(libc::EIO)
}

/// Opens `path` without the path rule (tests open a pty this way), sets raw mode and `baud`.
pub fn open_raw(path: &str, baud: u32) -> Result<i32, i32> {
    let speed = baud_const(baud).ok_or(libc::EINVAL)?;
    let c = std::ffi::CString::new(path).map_err(|_| libc::EINVAL)?;
    // SAFETY: c is a valid NUL-terminated string for the call's duration
    let fd = unsafe {
        libc::open(
            c.as_ptr(),
            libc::O_RDWR | libc::O_NOCTTY | libc::O_NONBLOCK | libc::O_CLOEXEC,
        )
    };
    if fd < 0 {
        return Err(errno());
    }
    match setup(fd, speed) {
        Ok(()) => Ok(fd),
        Err(e) => {
            // SAFETY: fd was opened above and is not shared yet
            unsafe { libc::close(fd) };
            Err(e)
        }
    }
}

fn setup(fd: i32, speed: libc::speed_t) -> Result<(), i32> {
    // SAFETY: fd is open; t is a plain struct filled by tcgetattr before use
    unsafe {
        if libc::isatty(fd) != 1 {
            return Err(libc::ENOTTY);
        }
        let mut t: libc::termios = std::mem::zeroed();
        if libc::tcgetattr(fd, &mut t) != 0 {
            return Err(errno());
        }
        libc::cfmakeraw(&mut t);
        t.c_cflag |= libc::CLOCAL | libc::CREAD;
        t.c_cflag &= !(libc::CSTOPB | libc::PARENB | libc::CRTSCTS);
        t.c_iflag &= !(libc::IXON | libc::IXOFF | libc::IXANY);
        t.c_cc[libc::VMIN] = 0;
        t.c_cc[libc::VTIME] = 0;
        if libc::cfsetispeed(&mut t, speed) != 0 || libc::cfsetospeed(&mut t, speed) != 0 {
            return Err(errno());
        }
        if libc::tcsetattr(fd, libc::TCSANOW, &t) != 0 {
            return Err(errno());
        }
        libc::tcflush(fd, libc::TCIOFLUSH);
    }
    Ok(())
}

/// The path rule, then open_raw.
pub fn open(path: &str, baud: u32) -> Result<i32, i32> {
    if !path_ok(path) {
        return Err(libc::EINVAL);
    }
    open_raw(path, baud)
}

fn wait(fd: i32, events: libc::c_short, timeout_ms: i32) -> Result<bool, i32> {
    let mut p = libc::pollfd {
        fd,
        events,
        revents: 0,
    };
    // SAFETY: one valid pollfd
    let r = unsafe { libc::poll(&mut p, 1, timeout_ms.clamp(0, 10_000)) };
    if r < 0 {
        let e = errno();
        return if e == libc::EINTR { Ok(false) } else { Err(e) };
    }
    if r == 0 {
        return Ok(false);
    }
    if p.revents & (libc::POLLERR | libc::POLLNVAL) != 0 {
        return Err(libc::EIO);
    }
    // POLLHUP with nothing to read: the device went away
    if p.revents & events == 0 && p.revents & libc::POLLHUP != 0 {
        return Err(libc::EIO);
    }
    Ok(true)
}

/// Bytes read (>= 1), 0 on timeout, or -errno.
pub fn read(fd: i32, buf: &mut [u8], timeout_ms: i32) -> i32 {
    if fd < 0 {
        return -libc::EBADF; // poll() skips a negative fd: it would look like a timeout
    }
    if buf.is_empty() {
        return 0;
    }
    match wait(fd, libc::POLLIN, timeout_ms) {
        Ok(false) => 0,
        Err(e) => -e,
        Ok(true) => {
            // SAFETY: buf is valid for buf.len() bytes
            let n = unsafe { libc::read(fd, buf.as_mut_ptr() as *mut libc::c_void, buf.len()) };
            if n > 0 {
                n as i32
            } else if n == 0 {
                -libc::EIO // readable and no byte: hung up
            } else {
                let e = errno();
                if e == libc::EAGAIN || e == libc::EINTR {
                    0
                } else {
                    -e
                }
            }
        }
    }
}

/// Bytes written (may be fewer than asked), 0 on timeout, or -errno.
pub fn write(fd: i32, buf: &[u8], timeout_ms: i32) -> i32 {
    if fd < 0 {
        return -libc::EBADF;
    }
    if buf.is_empty() {
        return 0;
    }
    match wait(fd, libc::POLLOUT, timeout_ms) {
        Ok(false) => 0,
        Err(e) => -e,
        Ok(true) => {
            // SAFETY: buf is valid for buf.len() bytes
            let n = unsafe { libc::write(fd, buf.as_ptr() as *const libc::c_void, buf.len()) };
            if n >= 0 {
                n as i32
            } else {
                let e = errno();
                if e == libc::EAGAIN || e == libc::EINTR {
                    0
                } else {
                    -e
                }
            }
        }
    }
}

pub fn close(fd: i32) -> i32 {
    if fd < 0 {
        return -libc::EBADF;
    }
    // SAFETY: the caller hands over an fd it opened with open() and no longer uses
    if unsafe { libc::close(fd) } == 0 {
        0
    } else {
        -errno()
    }
}

#[cfg(test)]
#[path = "serial_port_tests.rs"]
mod tests;
