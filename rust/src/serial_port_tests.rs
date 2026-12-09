// WP16: device serial ports over a pseudo-terminal (a real tty: termios applies to it).
use super::*;

/// A pty pair: (master fd, slave path).
fn pty() -> (i32, String) {
    // SAFETY: standard pty calls; ptsname's buffer is copied at once
    unsafe {
        let m = libc::posix_openpt(libc::O_RDWR | libc::O_NOCTTY);
        assert!(m >= 0);
        assert_eq!(libc::grantpt(m), 0);
        assert_eq!(libc::unlockpt(m), 0);
        let p = std::ffi::CStr::from_ptr(libc::ptsname(m))
            .to_string_lossy()
            .into_owned();
        (m, p)
    }
}

fn attrs(fd: i32) -> libc::termios {
    // SAFETY: fd is open, t is filled by tcgetattr
    unsafe {
        let mut t: libc::termios = std::mem::zeroed();
        assert_eq!(libc::tcgetattr(fd, &mut t), 0);
        t
    }
}

#[test]
fn s1_raw_mode_and_speed_are_set() {
    let (m, path) = pty();
    let fd = open_raw(&path, 115200).expect("open the pty slave");
    let t = attrs(fd);
    // SAFETY: t is a valid termios
    assert_eq!(unsafe { libc::cfgetospeed(&t) }, libc::B115200);
    assert_eq!(unsafe { libc::cfgetispeed(&t) }, libc::B115200);
    assert_eq!(
        t.c_lflag & (libc::ICANON | libc::ECHO | libc::ISIG),
        0,
        "raw: no line editing, echo or signals"
    );
    assert_eq!(
        t.c_iflag & (libc::ICRNL | libc::IXON),
        0,
        "raw: CR kept, no XON/XOFF"
    );
    assert_eq!(t.c_cflag & libc::CSIZE, libc::CS8);
    assert_eq!(
        t.c_cflag & (libc::PARENB | libc::CSTOPB | libc::CRTSCTS),
        0,
        "8N1, no flow control"
    );
    assert_ne!(t.c_cflag & libc::CLOCAL, 0);
    assert_eq!(close(fd), 0);
    unsafe { libc::close(m) };
}

#[test]
fn s2_bytes_pass_both_ways_unchanged_and_reads_time_out() {
    let (m, path) = pty();
    let fd = open_raw(&path, 9600).unwrap();
    let mut buf = [0u8; 64];
    let t0 = std::time::Instant::now();
    assert_eq!(
        read(fd, &mut buf, 200),
        0,
        "nothing there: a timeout, not EOF"
    );
    assert!(t0.elapsed().as_millis() >= 150);
    let sent = b"$GPRMC,1\r\n\xB5\x62\x00\x0D";
    unsafe { libc::write(m, sent.as_ptr() as *const libc::c_void, sent.len()) };
    let mut got = vec![];
    for _ in 0..20 {
        let n = read(fd, &mut buf, 200);
        assert!(n >= 0, "{n}");
        got.extend_from_slice(&buf[..n as usize]);
        if got.len() >= sent.len() {
            break;
        }
    }
    assert_eq!(got, sent, "raw: CR, 0x0D and binary unchanged");
    assert_eq!(write(fd, b"\xD3\x00\x13", 500), 3);
    let mut mb = [0u8; 8];
    let n = unsafe { libc::read(m, mb.as_mut_ptr() as *mut libc::c_void, 8) };
    assert_eq!(&mb[..n as usize], b"\xD3\x00\x13");
    close(fd);
    unsafe { libc::close(m) };
}

#[test]
fn s3_a_closed_far_end_is_an_error_not_a_hang() {
    let (m, path) = pty();
    let fd = open_raw(&path, 9600).unwrap();
    unsafe { libc::close(m) };
    let mut buf = [0u8; 16];
    let t0 = std::time::Instant::now();
    let n = read(fd, &mut buf, 1000);
    assert!(n < 0, "hung up: {n}");
    assert!(t0.elapsed().as_millis() < 900);
    close(fd);
}

#[test]
fn n1_refusals_carry_their_errno() {
    assert_eq!(open("/dev/ttyDOES_NOT_EXIST_WP16", 9600), Err(libc::ENOENT));
    assert_eq!(
        open_raw("/dev/null", 9600),
        Err(libc::ENOTTY),
        "not a terminal"
    );
    let (m, path) = pty();
    assert_eq!(
        open_raw(&path, 12345),
        Err(libc::EINVAL),
        "an odd speed is refused"
    );
    assert_eq!(open_raw(&path, 0), Err(libc::EINVAL));
    unsafe { libc::close(m) };
    assert_eq!(open_raw("/dev/tty\0x", 9600), Err(libc::EINVAL));
    assert_eq!(read(-1, &mut [0u8; 4], 10), -libc::EBADF);
    assert_eq!(write(-1, b"x", 10), -libc::EBADF);
    assert_eq!(close(-1), -libc::EBADF);
}

#[test]
fn n2_the_path_rule() {
    for ok in [
        "/dev/ttyS0",
        "/dev/ttyUSB0",
        "/dev/ttyHS1",
        "/dev/ttyMT2",
        "/dev/ttyACM0",
    ] {
        assert!(path_ok(ok), "{ok}");
    }
    for bad in [
        "/dev/tty",
        "/dev/null",
        "/dev/../etc/passwd",
        "/dev/tty/../../x",
        "/dev/ttyS0 ",
        "/data/ttyS0",
        "/dev/ttyS\u{e9}",
        "/dev/ttyS0;x",
        "/dev/ttyS0$x",
        "",
        "/dev/ttyAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
    ] {
        assert!(!path_ok(bad), "{bad}");
        if bad.len() < 70 {
            assert_eq!(open(bad, 9600), Err(libc::EINVAL), "{bad}");
        }
    }
}

#[test]
fn n3_every_offered_speed_is_known() {
    for b in BAUDS {
        assert!(baud_const(b).is_some(), "{b}");
    }
    assert!(baud_const(76800).is_none());
}
