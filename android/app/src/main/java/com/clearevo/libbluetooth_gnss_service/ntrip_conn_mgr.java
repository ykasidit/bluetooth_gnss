package com.clearevo.libbluetooth_gnss_service;


import java.io.Closeable;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;


public class ntrip_conn_mgr {

    static final int CONNECT_TIMEOUT_MILLIS = 10*1000;
    static final int CONNECTED_SOCKET_OPERATION_TIMEOUT_MILLIS = 20*1000;
    static final int HTTP_HEADER_READ_TIMEOUT_MILLIS = 10*1000;
    static final int SOURCETABLE_READ_TIMEOUT_MILLIS = 10*1000;

    static final String SOURCETABLE_STR = " 200 OK";
    static final String END_SOURCETABLE_STR = "ENDSOURCETABLE";
    static final String HTTP_RESPONSE_HEADER_END_FLAG = "\r\n"; //CRLF on its own line signals end of header
    static final String HTTP_200_OK_STR = "200 OK";
    static final int MAX_HTTP_HEADER_LINES = 100;
    static final int MAX_SOURCETABLE_LINES = 10*1000;

    String m_tcp_server_host;
    int m_tcp_server_port;

    InputStream m_sock_is;
    OutputStream m_sock_os;
    volatile Socket m_tcp_server_sock;
    List<Closeable> m_cleanup_closables;
    Thread m_conn_state_watcher;
    ArrayList<String> m_http_response_header_lines;
    String m_http_response_header_str;
    /** One read of the stream at most (as the old queue reader buffer). */
    public static final int READ_BUF_SIZE = 2048;
    static final String TAG = "btgnss_ntrip";
    volatile boolean closed = false;

    ntrip_conn_callbacks m_cb;
    String m_user;
    String m_pass;
    String m_mount_point;

    // TLS: a test installs a factory that trusts its own certificate; null = the system's
    static volatile SSLSocketFactory tls_factory = null;

    final boolean m_tls;
    final int m_version; // ntrip_cfg.V_AUTO / V1 / V2
    final boolean m_raw; // a plain TCP corrections stream: no request, no answer header

    public ntrip_conn_mgr(String tcp_server_host, final int tcp_server_port, String mount_point, String user, String pass, ntrip_conn_callbacks cb) throws Exception
    {
        this(ntrip_cfg.of(tcp_server_host, tcp_server_port, mount_point, user, pass), mount_point, cb);
    }

    /** One corrections source; mount_point "" asks for the sourcetable. */
    public ntrip_conn_mgr(ntrip_cfg c, String mount_point, ntrip_conn_callbacks cb) throws Exception
    {
        m_cb = cb;

        m_tcp_server_host = c.host;
        m_tcp_server_port = c.port;

        m_user = c.user;
        m_pass = c.pass;
        m_tls = c.tls;
        m_version = c.version;
        m_raw = ntrip_cfg.TYPE_TCP.equals(c.type);

        if (mount_point == null)
            throw new Exception("mount_point must not be null - use empty string for get_mount_point_list() target use cases");

        m_mount_point = mount_point;

        m_cleanup_closables = new ArrayList<Closeable>();
    }

    public ArrayList<String> get_mount_point_list() throws Exception
    {
        m_mount_point = ""; //use empty for get sourcetable
        ArrayList<String> mpl = connect_or_get_mount_point_list(true);
        return mpl;
    }

    public void connect() throws Exception
    {
        connect_or_get_mount_point_list(false);
    }

    // GGA for the caster: queued for the stream's own writer thread, never written by the caller
    // (the receiver's read thread, the watch loop). A source that takes no data (a raw TCP base,
    // a bridge that only sends) fills the socket: a write there blocks for good (R1-J1).
    static final int MAX_OUTGOING = 8; // lines waiting for the caster; the newest are kept
    static final String GGA_DROP_KEY = "ntrip: the caster takes no data";
    final LinkedBlockingQueue<byte[]> m_outgoing = new LinkedBlockingQueue<byte[]>();
    volatile queue_to_outputstream_writer_thread m_writer;

    public void send_buff_to_server(byte[] buff) throws Exception
    {
        final queue_to_outputstream_writer_thread w = m_writer;
        if (closed || w == null || !w.isAlive())
            throw new Exception("not connected to the caster");
        raw_rec.offer(raw_format.UP, 0, buff, buff.length); // every line for the caster; the request with the login never comes here
        if (offer_newest(m_outgoing, buff, MAX_OUTGOING))
            Log.repeat(TAG, GGA_DROP_KEY, GGA_DROP_KEY + ": " + MAX_OUTGOING + " lines waiting, the oldest dropped unsent");
    }

    // the one writer of the socket once the stream is up (the request was the connect thread's)
    void start_writer() {
        final queue_to_outputstream_writer_thread writer = new queue_to_outputstream_writer_thread(m_outgoing, m_sock_os);
        m_cleanup_closables.add(writer);
        writer.setDaemon(true);
        writer.start();
        m_writer = writer;
        if (closed)
            writer.close(); // close() ran before the writer was on its list
    }

    /** Adds buf, dropping the oldest past max; true when something was dropped. Never blocks. */
    static boolean offer_newest(LinkedBlockingQueue<byte[]> q, byte[] buf, int max) {
        boolean dropped = false;
        while (q.size() >= max) {
            q.poll();
            dropped = true;
        }
        q.add(buf);
        return dropped;
    }

    // the request versions one try sends: Auto asks NTRIP 2.0 first, then 1.0 on a refusal
    static int[] versions_for(int version) {
        if (version == ntrip_cfg.V_AUTO)
            return new int[]{ntrip_cfg.V2, ntrip_cfg.V1};
        return new int[]{version == ntrip_cfg.V2 ? ntrip_cfg.V2 : ntrip_cfg.V1};
    }

    /** Auto sends a 1.0 request after a 2.0 one unless the caster took it or refused the login. */
    static boolean try_older_version(String first_line) {
        if (first_line == null)
            return true; // closed without an answer: an old caster refusing the 2.0 request line
        final int code = ntrip_reason.status_code(first_line);
        return code != 401 && code != 403 && !first_line.contains(HTTP_200_OK_STR);
    }

    void open_socket() throws Exception {
        Log.d(TAG, "start opening tcp socket to the caster, port: " + m_tcp_server_port + (m_tls ? ", TLS" : ""));
        final Socket plain = new Socket();
        m_tcp_server_sock = plain; // close() during the connect ends it
        plain.connect(new InetSocketAddress(m_tcp_server_host, m_tcp_server_port), CONNECT_TIMEOUT_MILLIS);
        if (closed)
            throw new Exception("closed while connecting");
        if (m_tls) {
            final SSLSocketFactory f = tls_factory != null ? tls_factory : (SSLSocketFactory) SSLSocketFactory.getDefault();
            final SSLSocket ss = (SSLSocket) f.createSocket(plain, m_tcp_server_host, m_tcp_server_port, true);
            // the caster's certificate must name the host typed, as a browser checks
            final javax.net.ssl.SSLParameters p = ss.getSSLParameters();
            p.setEndpointIdentificationAlgorithm("HTTPS");
            ss.setSSLParameters(p);
            ss.setSoTimeout(CONNECT_TIMEOUT_MILLIS);
            m_tcp_server_sock = ss;
            ss.startHandshake();
        }
        if (!m_tcp_server_sock.isConnected())
            throw new Exception("connect failed");
        try {
            if (m_cb != null) {
                m_cb.on_target_tcp_connected();
            }
        } catch (Exception e) {
            Log.d(TAG, "callback on_tcp_connected exception: "+Log.getStackTraceString(e));
        }

        //now we're connected
        m_tcp_server_sock.setSoTimeout(CONNECTED_SOCKET_OPERATION_TIMEOUT_MILLIS);

        // buffered for mark/reset: the CRLF that ends the caster's answer is skipped before the
        // reader (L16-J2); not PushbackInputStream: its read(buf) blocks for more after an unread byte
        m_sock_is = new java.io.BufferedInputStream(m_tcp_server_sock.getInputStream());
        m_sock_os = m_tcp_server_sock.getOutputStream();
        m_cleanup_closables.add(m_sock_is);
        m_cleanup_closables.add(m_sock_os);
        Log.d(TAG, "done opening tcp socket to the caster, port: " + m_tcp_server_port);
    }

    // the refused try's socket, before the request in the next version
    void close_socket() {
        try {
            m_tcp_server_sock.close();
        } catch (Exception e) {
        }
        m_cleanup_closables.remove(m_sock_is);
        m_cleanup_closables.remove(m_sock_os);
    }

    public ArrayList<String> connect_or_get_mount_point_list(boolean get_mount_point_list) throws Exception
    {
        Log.d(TAG, "connect() start");

        if (closed) {
            throw new Exception("this instance was already closed - please used a new() instance");
        }

        try {

            //for a doc on an example of the spec - see http://www.wsrn3.org/CONTENT/Reference/Reference_NTRIP-V1-Tech-paper.pdf
            //An example implementation can be studied from: https://github.com/OneStopTransport/api-ntrip-java-client/blob/master/NTRIPLib/src/com/ntrip/NTRIPService.java - I hereby give full credit and respect to its authors...

            String resp_header_first_line = "";
            if (m_raw) {
                if (get_mount_point_list)
                    throw new Exception("a TCP corrections source has no stream list");
                open_socket();
            } else {
                final int[] versions = versions_for(m_version);
                for (int vi = 0; vi < versions.length; vi++) {
                    open_socket();
                    String request_msg = gen_http_request_msg(m_mount_point, m_user, m_pass, m_tcp_server_host, m_tcp_server_port, versions[vi]);
                    Log.d(TAG, "request_msg: " + request_for_log(request_msg, m_tcp_server_host, m_mount_point));
                    //read HTTP Response header
                    ArrayList<String> http_response_header_lines;
                    try {
                        m_sock_os.write(request_msg.getBytes("ascii"));
                        http_response_header_lines = read_is_get_lines_until(m_sock_is, HTTP_RESPONSE_HEADER_END_FLAG, MAX_HTTP_HEADER_LINES, HTTP_HEADER_READ_TIMEOUT_MILLIS);
                    } catch (java.net.SocketException e) {
                        // a caster that closes with our header lines unread resets the connection: no answer either
                        if (vi + 1 >= versions.length || closed)
                            throw e;
                        http_response_header_lines = new ArrayList<>();
                    }
                    final String first = http_response_header_lines.isEmpty() ? null : http_response_header_lines.get(0);
                    if (vi + 1 < versions.length && !closed && try_older_version(first)) {
                        Log.d(TAG, "the caster did not take the NTRIP 2.0 request (" + (first == null ? "no answer" : "status " + ntrip_reason.status_code(first)) + "), sending 1.0");
                        close_socket();
                        continue;
                    }
                    if (first == null) {
                        throw new Exception("failed to read http response header...");
                    }
                    m_http_response_header_lines = http_response_header_lines;
                    m_http_response_header_str = array_list_string_concat(m_http_response_header_lines);
                    resp_header_first_line = first;
                    break;
                }

                //handle the read http response headers...
                boolean resp_header_first_line_says_ok = resp_header_first_line.contains(HTTP_200_OK_STR);
                Log.d(TAG, "caster answered: " + resp_header_first_line.trim());
                if (resp_header_first_line_says_ok) {
                    Log.d(TAG, "resp_header_first_line_says_ok");
                } else {
                    throw new Exception("non-successful ntrip server resp_header_first_line: " + resp_header_first_line);
                }
            }

            //From here on the inputstream is pointing at the HTTP BODY

            InputStream body = m_sock_is;
            if (get_mount_point_list) {

                //read sourcetable and return here in this if block
                if (!resp_header_first_line.contains(SOURCETABLE_STR))
                    throw new Exception("get_mount_point_list failed as server resp_header_first_line: ["+resp_header_first_line+"] does not contain: ["+SOURCETABLE_STR+"] - resp_header_first_line: " + resp_header_first_line);
                // an NTRIP 2.0 caster answers in HTTP form, its table possibly chunked
                if (resp_header_first_line.startsWith("HTTP/") && (read_http_header(m_sock_is) & HDR_CHUNKED) != 0)
                    body = new chunked_input(m_sock_is);
                ArrayList<String> sourcetable_lines = read_is_get_lines_until(body, END_SOURCETABLE_STR, MAX_SOURCETABLE_LINES, SOURCETABLE_READ_TIMEOUT_MILLIS);
                Collections.sort(sourcetable_lines);
                Log.d(TAG, "sourcetable: " + sourcetable_lines.size() + " lines");
                return sourcetable_lines;

            } else if (!m_raw) {

                // casters answer an unknown/offline mountpoint with "SOURCETABLE 200 OK": that is not RTCM
                if (resp_header_first_line.contains("SOURCETABLE"))
                    throw new Exception("mountpoint not available on this caster (it replied with its sourcetable)");
                //follow through to start the reader loop, which hands each read to the callbacks
                if (!resp_header_first_line.contains(HTTP_200_OK_STR))
                    throw new Exception("connect to mount_point failed as server resp_header_first_line does not contain: ["+HTTP_200_OK_STR+"] - resp_header_first_line: " + resp_header_first_line);

            }

            // if control reaches here means we are in mountpoint connect mode...

            // close() ran during the lookup / connect / header read: no stream for a stopped try
            if (closed)
                throw new Exception("closed while connecting");

            if (!m_raw) {
                // the blank line after "ICY 200 OK" is not correction data: RTCM 3 starts with 0xD3,
                // so leading CR / LF bytes already here are the header's end
                // an HTTP answer ("HTTP/1.1 200 OK", NTRIP 2 style) has header lines before the data:
                // read them through the blank line so they are not taken for RTCM (L17-J1)
                // an NTRIP 2 caster answers an unknown mountpoint with its table: Content-Type gnss/sourcetable (L18-J1)
                if (resp_header_first_line.startsWith("HTTP/")) {
                    final int h = read_http_header(m_sock_is);
                    if ((h & HDR_TABLE) != 0)
                        throw new Exception("mountpoint not available on this caster (it replied with its sourcetable)");
                    if ((h & HDR_CHUNKED) != 0)
                        body = new chunked_input(m_sock_is); // NTRIP 2.0 data in HTTP/1.1 chunks
                }
                if (body == m_sock_is)
                    skip_header_end(m_sock_is);
            }

            start_writer();

            // ONE loop reads the stream and hands each read on (batray_merge phase 5): no queue between a
            // reader thread and a watcher, which dropped the last reads when the caster closed right
            // after sending them (the watcher saw the reader dead before it drained the queue)
            final InputStream in = body;
            m_conn_state_watcher = new Thread() {
                public void run() {
                    Log.d(TAG, "ntrip m_conn_state_watcher "+hashCode()+" start");
                    final byte[] buf = new byte[READ_BUF_SIZE];
                    Exception end = null;
                    int loop = 0;
                    try {
                        while (m_conn_state_watcher == this && !closed) {
                            final int n = in.read(buf); // bounded by the socket's read timeout; close() ends it
                            if (n <= 0)
                                throw new java.io.EOFException("invalid n_read reading from input stream: " + n);
                            m_cb.on_read(java.util.Arrays.copyOf(buf, n));
                            loop++;
                        }
                    } catch (Exception e) {
                        end = e;
                    }
                    if (closed || m_conn_state_watcher != this) {
                        Log.d(TAG, "m_conn_state_watcher ending with signal from close()");
                        Log.d(TAG, "ntrip m_conn_state_watcher "+hashCode()+" done");
                        return; // our own close(): not a lost stream
                    }
                    Log.d(TAG, "ntrip reader loop " + loop + " ending with exception: " + Log.getStackTraceString(end));
                    Log.d(TAG, "m_conn_state_watcher ending with exception: " + end); // the stack is in the line above
                    m_read_timed_out = end instanceof java.net.SocketTimeoutException;
                    release_stream(); // the stream ended on its own: its socket closes now, as the old reader's try (P5-1)
                    // written before the callback: it lifts a quiet retry's switch on this
                    // thread, and the "done" line then came once per retry (L23-J2)
                    Log.d(TAG, "ntrip m_conn_state_watcher "+hashCode()+" done");
                    try {
                        if (m_cb != null) {
                            m_cb.on_target_tcp_disconnected();
                        }
                    } catch (Exception ee) {}
                }
            };
            m_conn_state_watcher.start();
        } catch (Exception e) {
            if (closed)
                Log.d(TAG, "connect() stopped: closed during the try"); // the person's stop, not a failure (L5-J3)
            else
                Log.d(TAG, "connect() exception: " + Log.short_stack(e, 6));
            close();
            throw e;
        }
        return null;
    }


    /** Closes the socket and the stream's threads, without marking the manager closed by its owner. */
    void release_stream() {
        try {
            final Socket s = m_tcp_server_sock;
            if (s != null)
                s.close();
        } catch (Exception e) {
            // closing what already failed
        }
        for (Closeable c : new ArrayList<>(m_cleanup_closables)) {
            try {
                c.close();
            } catch (Exception e) {
                // as close()
            }
        }
    }

    // the stream ended on our own read timeout (the caster sent nothing), not the caster's close
    volatile boolean m_read_timed_out = false;

    static final int HDR_TABLE = 1, HDR_CHUNKED = 2;

    /** Reads an HTTP answer's header through its blank line: HDR_TABLE for a sourcetable body, HDR_CHUNKED for chunked data. */
    static int read_http_header(InputStream is) throws Exception {
        final byte[] buf = new byte[READ_BUF_SIZE];
        int flags = 0;
        for (int i = 0; i <= MAX_HTTP_HEADER_LINES; i++) {
            final byte[] line = bytes_readline(is, buf);
            if (line == null)
                throw new Exception("the caster's answer ended inside its header");
            final String l = new String(line, StandardCharsets.US_ASCII).trim().toLowerCase(java.util.Locale.ROOT);
            if (l.isEmpty())
                return flags;
            if (l.startsWith("transfer-encoding:") && l.contains("chunked"))
                flags |= HDR_CHUNKED;
            if (l.startsWith("content-type:") && l.contains("gnss/sourcetable"))
                flags |= HDR_TABLE;
        }
        throw new Exception("the caster's answer header has more than " + MAX_HTTP_HEADER_LINES + " lines");
    }

    /** Reads an HTTP answer's header through its blank line; true when the body is a sourcetable. */
    static boolean skip_http_header(InputStream is) throws Exception {
        return (read_http_header(is) & HDR_TABLE) != 0;
    }

    static void skip_header_end(InputStream is) throws java.io.IOException {
        while (is.available() > 0) {
            is.mark(1);
            final int b = is.read();
            if (b < 0)
                return;
            if (b != '\r' && b != '\n') {
                is.reset();
                return;
            }
        }
    }

    static String to_base64(String src) throws Exception
    {
        return Base64.encodeToString(src.getBytes("ascii"), Base64.NO_WRAP); // one header line, any length
    }


    // the request as the trace may hold it: no credentials, caster host or mountpoint name
    static String request_for_log(String req, String host, String mount) {
        String s = req.replaceAll("Authorization: Basic \\S+", "Authorization: Basic ***");
        if (host != null && !host.isEmpty())
            s = s.replace(host, "(host)");
        if (mount != null && !mount.isEmpty())
            s = s.replace(mount, "(mountpoint)");
        return s;
    }

    public static String gen_http_request_msg(String get_path, String user, String pass, String host, int port) throws Exception
    {
        return gen_http_request_msg(get_path, user, pass, host, port, ntrip_cfg.V1);
    }

    /** The stream (or "" = sourcetable) request: NTRIP 1.0 (HTTP/1.0) or 2.0 (HTTP/1.1 + Ntrip-Version). */
    public static String gen_http_request_msg(String get_path, String user, String pass, String host, int port, int version) throws Exception
    {
        final boolean v2 = version == ntrip_cfg.V2;
        String request_msg = "GET /" + get_path + (v2 ? " HTTP/1.1\r\n" : " HTTP/1.0\r\n");
        String host_encap = host;
        if (host.contains(":")) {
                // Assume it's an IPv6 address
                host_encap = "[" + host + "]";
        }
        if (v2) {
            request_msg += "Host: " + host_encap + ":" + port + "\r\n";
            request_msg += "Ntrip-Version: Ntrip/2.0\r\n";
            request_msg += "User-Agent: NTRIP Bluetooth-GNSS-Android-App/2.0\r\n";
        } else {
            request_msg += "User-Agent: NTRIP Bluetooth-GNSS-Android-App-1.0\r\n";
        }
        request_msg += "Accept: */*\r\n";
        if (!v2)
            request_msg += "Host: " + host_encap + ":" + port + "\r\n";
        request_msg += "Connection: close\r\n";
        // a caster without a login: no Authorization line at all
        if (user != null && pass != null && !user.isEmpty()) {
            String user_pass = user + ":" + pass;
            // never log this: it is the password (the trace log is shared from the app)
            request_msg += "Authorization: Basic " + to_base64(user_pass) + "\r\n";
        } else {
            Log.d(TAG, "not using Authrorization as no user or pass specified...");
        }
        request_msg += "\r\n";
        return request_msg;
    }

    public static final byte[] CRLF = {0x0D, 0x0A};
    static public byte[] bytes_readline(InputStream bis, byte[] tmp_read_buffer) throws Exception
    {
        final int read_buffer_max_len = tmp_read_buffer.length;
        int read;
        for (int i = 0; i < read_buffer_max_len; i++) {
            read = bis.read();
            if (read == -1) {
                return null;
            }
            tmp_read_buffer[i] = (byte) read;
            // a line ends at LF (CR LF, or a bare LF from a caster that sends one: L18-J2)
            if (tmp_read_buffer[i] == CRLF[1]) {
                //ok we got CRLF now so copy and return a new array until this position
                final int total_read_bytes = i+1;
                byte[] readline_buffer = new byte[total_read_bytes];
                System.arraycopy(tmp_read_buffer, 0, readline_buffer, 0, total_read_bytes);
                return readline_buffer;
            }
        }
        return null;
    }



    public static ArrayList<String> read_is_get_lines_until(InputStream is, String end_flag, int max_lines_throw_thereafter, int timeout_millis) throws Exception
    {
        //already set so impossible at runtime - so no need - inputstream_to_queue_reader_thread.debug_break_on_avail_0 = false;
        byte[] tmp_read_buf = new byte[READ_BUF_SIZE];
        ArrayList<String> lines = new ArrayList<String>();
        byte[] resp_line_bytes = null;
        while ((resp_line_bytes = bytes_readline(is, tmp_read_buf)) != null) {
            String read_line = new String(resp_line_bytes,  StandardCharsets.UTF_8);

            if (read_line.trim().endsWith(HTTP_200_OK_STR)) {
                lines.add(read_line);
                break;
            }

            // the line as read ends in CR LF: a word flag ("ENDSOURCETABLE") is compared without it,
            // else the list ended only at the caster's close - or at our read timeout (R10-C3)
            if (read_line.equals(end_flag) || (!end_flag.trim().isEmpty() && read_line.trim().equals(end_flag))) {
                break;
            }
            if (lines.size() > max_lines_throw_thereafter) {
                throw new Exception("invalid response - n lines > max_lines_throw_thereafter: "+max_lines_throw_thereafter);
            }

            lines.add(read_line);
        }

        return lines;
    }

    public static String array_list_string_concat(ArrayList<String> lines)
    {
        StringBuffer sb = new StringBuffer();
        for (String line: lines) {
            sb.append(line);
        }
        return sb.toString();
    }

    public boolean is_connected()
    {
        if (closed) {
            return false;
        }
        final Socket s = m_tcp_server_sock;
        //return (m_conn_state_watcher != null && m_conn_state_watcher.isAlive() && m_tcp_server_sock != null && m_tcp_server_sock.isConnected());
        return (s != null && s.isConnected() && m_conn_state_watcher != null && m_conn_state_watcher.isAlive());
    }


    public void close()
    {
        Log.d(TAG, "close()");
        closed = true;

        if (m_conn_state_watcher != null) {
            try {
                m_conn_state_watcher.interrupt();
                m_conn_state_watcher = null;
            } catch (Exception e) {
            }
        }

        try {
            if (m_tcp_server_sock != null) {
                m_tcp_server_sock.close();
            }
        } catch (Exception e) {
        }
        m_tcp_server_sock = null;

        for (Closeable closeable : new ArrayList<>(m_cleanup_closables)) {
            try {
                closeable.close();
            } catch (Exception e) {
            }
        }
        m_cleanup_closables.clear();
    }

}
