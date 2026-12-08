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
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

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
    Socket m_tcp_server_sock;
    List<Closeable> m_cleanup_closables;
    Thread m_conn_state_watcher;
    ArrayList<String> m_http_response_header_lines;
    String m_http_response_header_str;
    LinkedBlockingQueue<byte[]> m_incoming_buffers;
    static final String TAG = "btgnss_ntrip";
    volatile boolean closed = false;

    ntrip_conn_callbacks m_cb;
    String m_user;
    String m_pass;
    String m_mount_point;

    public ntrip_conn_mgr(String tcp_server_host, final int tcp_server_port, String mount_point, String user, String pass, ntrip_conn_callbacks cb) throws Exception
    {
        m_cb = cb;

        m_tcp_server_host = tcp_server_host;
        m_tcp_server_port = tcp_server_port;

        m_user = user;
        m_pass = pass;

        if (mount_point == null)
            throw new Exception("mount_point must not be null - use empty string for get_mount_point_list() target use cases");

        m_mount_point = mount_point;

        m_cleanup_closables = new ArrayList<Closeable>();
        m_incoming_buffers = new LinkedBlockingQueue<byte[]>();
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

    public void send_buff_to_server(byte[] buff) throws Exception
    {
        m_sock_os.write(buff);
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

            //open client socket to target tcp server
            Log.d(TAG, "start opening tcp socket to the caster, port: " + m_tcp_server_port);

            InetSocketAddress sock_addr = new InetSocketAddress(m_tcp_server_host, m_tcp_server_port);
            if (m_tcp_server_port == 443) {
                Log.d(TAG, "using ssl conn for specified port 443");
                SSLSocketFactory sslsocketfactory = (SSLSocketFactory) SSLSocketFactory.getDefault();
                SSLSocket sslsocket = (SSLSocket) sslsocketfactory.createSocket(m_tcp_server_host, m_tcp_server_port);
                m_tcp_server_sock = sslsocket;
            } else {
                m_tcp_server_sock = new Socket();
                m_tcp_server_sock.connect(sock_addr, CONNECT_TIMEOUT_MILLIS);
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


            String request_msg = gen_http_request_msg(m_mount_point, m_user, m_pass, m_tcp_server_host, m_tcp_server_port);
            Log.d(TAG, "request_msg: " + request_for_log(request_msg, m_tcp_server_host, m_mount_point));
            m_sock_os.write(request_msg.getBytes("ascii"));

            //read HTTP Response header
            ArrayList<String> http_response_header_lines = read_is_get_lines_until(m_sock_is, HTTP_RESPONSE_HEADER_END_FLAG, MAX_HTTP_HEADER_LINES, HTTP_HEADER_READ_TIMEOUT_MILLIS);
            if (http_response_header_lines.size() ==  0) {
                throw new Exception("failed to read http response header...");
            }
            m_http_response_header_lines = http_response_header_lines;
            m_http_response_header_str = array_list_string_concat(m_http_response_header_lines);

            //if control reaches here means http_response_header_lines.size() > 0 so get directly
            String resp_header_first_line = http_response_header_lines.get(0);

            //handle the read http response headers...
            boolean resp_header_first_line_says_ok = resp_header_first_line.contains(HTTP_200_OK_STR);
            Log.d(TAG, "caster answered: " + resp_header_first_line.trim());
            if (resp_header_first_line_says_ok) {
                Log.d(TAG, "resp_header_first_line_says_ok");
            } else {
                throw new Exception("non-successful ntrip server resp_header_first_line: " + resp_header_first_line);
            }

            //From here on the inputstream is pointing at the HTTP BODY

            if (get_mount_point_list) {

                //read sourcetable and return here in this if block
                if (!resp_header_first_line.contains(SOURCETABLE_STR))
                    throw new Exception("get_mount_point_list failed as server resp_header_first_line: ["+resp_header_first_line+"] does not contain: ["+SOURCETABLE_STR+"] - resp_header_first_line: " + resp_header_first_line);

                ArrayList<String> sourcetable_lines = read_is_get_lines_until(m_sock_is, END_SOURCETABLE_STR, MAX_SOURCETABLE_LINES, SOURCETABLE_READ_TIMEOUT_MILLIS);
                Collections.sort(sourcetable_lines);
                Log.d(TAG, "sourcetable: " + sourcetable_lines.size() + " lines");
                return sourcetable_lines;

            } else {

                // casters answer an unknown/offline mountpoint with "SOURCETABLE 200 OK": that is not RTCM
                if (resp_header_first_line.contains("SOURCETABLE"))
                    throw new Exception("mountpoint not available on this caster (it replied with its sourcetable)");
                //follow through to start inputstream_to_queue_reader_thread which will return data buffers read via callbacks...
                if (!resp_header_first_line.contains(HTTP_200_OK_STR))
                    throw new Exception("connect to mount_point failed as server resp_header_first_line does not contain: ["+HTTP_200_OK_STR+"] - resp_header_first_line: " + resp_header_first_line);

            }

            // if control reaches here means we are in mountpoint connect mode...

            // close() ran during the lookup / connect / header read: no stream for a stopped try
            if (closed)
                throw new Exception("closed while connecting");

            // the blank line after "ICY 200 OK" is not correction data: RTCM 3 starts with 0xD3,
            // so leading CR / LF bytes already here are the header's end
            // an HTTP answer ("HTTP/1.1 200 OK", NTRIP 2 style) has header lines before the data:
            // read them through the blank line so they are not taken for RTCM (L17-J1)
            // an NTRIP 2 caster answers an unknown mountpoint with its table: Content-Type gnss/sourcetable (L18-J1)
            if (resp_header_first_line.startsWith("HTTP/") && skip_http_header(m_sock_is))
                throw new Exception("mountpoint not available on this caster (it replied with its sourcetable)");
            skip_header_end(m_sock_is);

            //start thread to read from socket to incoming_buffer
            inputstream_to_queue_reader_thread incoming_thread = new inputstream_to_queue_reader_thread(m_sock_is, m_incoming_buffers);
            m_cleanup_closables.add(incoming_thread);
            incoming_thread.start();

            if (incoming_thread.isAlive() == false)
                throw new Exception("incoming_thread died - not opening client socket...");

            final inputstream_to_queue_reader_thread sock_is_reader_thread = incoming_thread;

            //watch ntrip socket state and both threads above
            m_conn_state_watcher = new Thread() {
                public void run() {
                    Log.d(TAG, "ntrip m_conn_state_watcher "+hashCode()+" start");
                    while (m_conn_state_watcher == this) {
                        try {
                            if (closed)
                                break; //if close() was called then dont notify on_bt_disconnected or on_target_tcp_disconnected
                            if (!sock_is_reader_thread.isAlive()) {
                                throw new Exception("sock_is_reader_thread died");
                            }
                            // block until data (no busy wait); the timeout re-checks closed and the reader thread
                            byte[] ntrip_buf = m_incoming_buffers.poll(500, TimeUnit.MILLISECONDS);
                            if (ntrip_buf != null)
                                m_cb.on_read(ntrip_buf);
                        } catch (Exception e) {
                            if (e instanceof InterruptedException) {
                                Log.d(TAG, "m_conn_state_watcher ending with signal from close()");
                            } else {
                                Log.d(TAG, "m_conn_state_watcher ending with exception: " + Log.getStackTraceString(e));
                                m_read_timed_out = sock_is_reader_thread.m_end instanceof java.net.SocketTimeoutException;
                                // written before the callback: it lifts a quiet retry's switch on this
                                // thread, and the "done" line then came once per retry (L23-J2)
                                Log.d(TAG, "ntrip m_conn_state_watcher "+hashCode()+" done");
                                try {
                                    if (m_cb != null) {
                                        m_cb.on_target_tcp_disconnected();
                                    }
                                } catch (Exception ee) {}
                                return;
                            }
                            break;
                        }
                    }
                    Log.d(TAG, "ntrip m_conn_state_watcher "+hashCode()+" done");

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


    // the stream ended on our own read timeout (the caster sent nothing), not the caster's close
    volatile boolean m_read_timed_out = false;

    /** Reads an HTTP answer's header through its blank line; true when the body is a sourcetable. */
    static boolean skip_http_header(InputStream is) throws Exception {
        final byte[] buf = new byte[inputstream_to_queue_reader_thread.MAX_READ_BUF_SIZE];
        boolean table = false;
        for (int i = 0; i <= MAX_HTTP_HEADER_LINES; i++) {
            final byte[] line = bytes_readline(is, buf);
            if (line == null)
                throw new Exception("the caster's answer ended inside its header");
            final String l = new String(line, StandardCharsets.US_ASCII).trim().toLowerCase(java.util.Locale.ROOT);
            if (l.isEmpty())
                return table;
            if (l.startsWith("transfer-encoding:") && l.contains("chunked"))
                throw new Exception("the caster sends chunked data, which this app does not read");
            if (l.startsWith("content-type:") && l.contains("gnss/sourcetable"))
                table = true;
        }
        throw new Exception("the caster's answer header has more than " + MAX_HTTP_HEADER_LINES + " lines");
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
        String request_msg = "GET /" + get_path + " HTTP/1.0\r\n";
        String host_encap = host;
        if (host.contains(":")) {
                // Assume it's an IPv6 address
                host_encap = "[" + host + "]";
        }
        request_msg += "User-Agent: NTRIP Bluetooth-GNSS-Android-App-1.0\r\n";
        request_msg += "Accept: */*\r\n";
        request_msg += "Host: " + host_encap + ":" + port + "\r\n";
        request_msg += "Connection: close\r\n";
        if (user != null && pass != null) {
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
        byte[] tmp_read_buf = new byte[inputstream_to_queue_reader_thread.MAX_READ_BUF_SIZE];
        ArrayList<String> lines = new ArrayList<String>();
        byte[] resp_line_bytes = null;
        while ((resp_line_bytes = bytes_readline(is, tmp_read_buf)) != null) {
            String read_line = new String(resp_line_bytes,  StandardCharsets.UTF_8);

            if (read_line.trim().endsWith(HTTP_200_OK_STR)) {
                lines.add(read_line);
                break;
            }

            if (read_line.equals(end_flag)) {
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
        //return (m_conn_state_watcher != null && m_conn_state_watcher.isAlive() && m_tcp_server_sock != null && m_tcp_server_sock.isConnected());
        return (m_tcp_server_sock != null && m_tcp_server_sock.isConnected() && m_conn_state_watcher != null && m_conn_state_watcher.isAlive());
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

        for (Closeable closeable : m_cleanup_closables) {
            try {
                closeable.close();
            } catch (Exception e) {
            }
        }
        m_cleanup_closables.clear();
    }

}
