package com.clearevo.libbluetooth_gnss_service;

import static com.clearevo.libbluetooth_gnss_service.NativeParser.feed_bytes;
import static com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service.log;
import static com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service.nordic_uart_service_uuid;
import static com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service.nus_chrc_tx_uuid;
import static com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service.qstarz_chrc_tx_uuid;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothSocket;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.ParcelUuid;
import android.os.Parcelable;

import androidx.annotation.NonNull;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;


public class rfcomm_conn_mgr implements gnss_link {

    volatile BluetoothSocket m_bluetooth_socket; // connect thread writes, close() reads (R37-1)
    InputStream m_sock_is;
    OutputStream m_sock_os;
    Socket m_tcp_server_sock;
    public BluetoothDevice m_target_bt_server_dev;

    List<Closeable> m_cleanup_closables;
    volatile Thread m_conn_state_watcher;

    //ConcurrentLinkedQueue<byte[]> m_incoming_buffers; - now loop read and parse directly - parsing is almost instant anyway
    LinkedBlockingQueue<byte[]> m_outgoing_buffers;

    public static final int RFCOMM_READ_BUFF_SIZE = 4*1024;
    public static final int RFCOMM_READ_DEFAULT_BLOCK_LEN = 128; //this is the common n read seend from read into buffer for an older badelf gps and should be safe in general
    final int MAX_SDP_FETCH_DURATION_SECS = 15;
    final int BTINCOMING_QUEUE_MAX_LEN = 100;
    static final String TAG = "btgnss_rfcmgr";
    static final String SPP_UUID_PREFIX = "00001101";
    static final UUID SPP_WELL_KNOWN_UUNID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    String m_tcp_server_host;
    int m_tcp_server_port;
    boolean m_secure = true;
    volatile boolean closed = false;
    Parcelable[] m_fetched_uuids = null;
    Context m_context;

    private final BroadcastReceiver mReceiver = new BroadcastReceiver() {
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();

            if (BluetoothDevice.ACTION_UUID.equals(action)) {
                // from https://stackoverflow.com/questions/14812326/android-bluetooth-get-uuids-of-discovered-devices
                // This is when we can be assured that fetchUuidsWithSdp has completed.
                // So get the uuids and call fetchUuidsWithSdp on another device in list

                Log.d(TAG, "broadcastreceiver: got BluetoothDevice.ACTION_UUID");
                BluetoothDevice deviceExtra = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                Parcelable[] uuidExtra = intent.getParcelableArrayExtra(BluetoothDevice.EXTRA_UUID);
                Log.d(TAG, "broadcastreceiver: DeviceExtra: " + deviceExtra + " uuidExtra: " + uuidExtra);

                if (uuidExtra != null) {
                    for (Parcelable p : uuidExtra) {
                        Log.d(TAG, "in broadcastreceiver: uuidExtra parcelable part: " + p);
                    }
                    m_fetched_uuids = uuidExtra;
                } else {
                    Log.d(TAG, "broadcastreceiver: uuidExtra == null");
                }
            }
        }
    };


    public static boolean is_bluetooth_on() {

        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter != null) {
            return adapter.isEnabled();
        }

        return false;
    }


    //use this ctor for readline callback mode
    public rfcomm_conn_mgr(BluetoothDevice target_bt_server_dev, boolean secure, Context context, boolean ble_mode, rfcomm_conn_callbacks cb) throws Exception {
        m_secure = secure;
        m_ble_mode = ble_mode;
        init(target_bt_server_dev, secure, null, 0, context, cb);
    }

    //use this ctor and specify tcp_server_host, tcp_server_port for connect-and-stream-data-to-your-tcp-server mode
    public rfcomm_conn_mgr(BluetoothDevice target_bt_server_dev, boolean secure, final String tcp_server_host, final int tcp_server_port, Context context, rfcomm_conn_callbacks cb) throws Exception {
        init(target_bt_server_dev, secure, tcp_server_host, tcp_server_port,context, cb);
    }

    rfcomm_conn_callbacks m_rfcomm_to_tcp_callbacks;

    private void init(BluetoothDevice target_bt_server_dev, boolean secure, final String tcp_server_host, final int tcp_server_port, Context context, rfcomm_conn_callbacks cb) throws Exception {
        m_context = context;
        m_secure = secure;
        m_rfcomm_to_tcp_callbacks = cb;

        if (tcp_server_host == null) {
            Log.d(TAG, "tcp_server_host null so disabled conencting to tcp server mode...");
        }

        if (context == null) {
            throw new Exception("invalid context supplied is null");
        }

        if (target_bt_server_dev == null) {
            throw new Exception("invalid target_bt_server_dev supplied is null");
        }

        m_target_bt_server_dev = target_bt_server_dev;

        m_tcp_server_host = tcp_server_host;
        m_tcp_server_port = tcp_server_port;

        m_cleanup_closables = new ArrayList<Closeable>();
        m_outgoing_buffers = new LinkedBlockingQueue<>();// ConcurrentLinkedQueue<byte[]>();
        //m_incoming_buffers = new ConcurrentLinkedQueue<byte[]>();

        if (m_target_bt_server_dev == null)
            throw new Exception("m_target_bt_server_dev not specified");

        IntentFilter filter = new IntentFilter(BluetoothDevice.ACTION_UUID);
        m_context.registerReceiver(mReceiver, filter);
    }


    public UUID fetch_dev_uuid_with_prefix(String uuid_prefix) throws Exception {
        //BluetoothAdapter.getDefaultAdapter().cancelDiscovery();

        //always fetch fresh data from sdp - rfcomm channel numbers can change
        m_fetched_uuids = null;
        boolean fret = m_target_bt_server_dev.fetchUuidsWithSdp();
        if (!fret) {
            throw new Exception("fetchUuidsWithSdp returned false...");
        }
        Log.d(TAG, "fetch uuid started");


        final int total_wait_millis = MAX_SDP_FETCH_DURATION_SECS * 1000;
        final int fetch_recheck_steps = 30;
        final int fetch_recheck_step_duration = total_wait_millis / fetch_recheck_steps;

        for (int retry = 0; retry < fetch_recheck_steps; retry++) {

            if (m_fetched_uuids != null) {
                Log.d(TAG, "fetch uuid complete at retry: " + retry);
                break; //fetch uuid success
            }
            Thread.sleep(fetch_recheck_step_duration);
            Log.d(TAG, "fetch uuid still not complete at retry: " + retry);
        }


        if (m_fetched_uuids == null) {
            throw new Exception("failed to get uuids from target device");
        }

        UUID found_spp_uuid = null;
        for (Parcelable parcelable : m_fetched_uuids) {

            if (parcelable == null) {
                continue;
            }

            if (!(parcelable instanceof ParcelUuid))
                continue;
            ParcelUuid parcelUuid = (ParcelUuid) parcelable;

            UUID this_uuid = parcelUuid.getUuid();
            if (this_uuid == null) {
                continue;
            }

            //Log.d(TAG, "target_dev uuid: " + uuid.toString());
            //00001101-0000-1000-8000-00805f9b34fb
            if (this_uuid.toString().startsWith(uuid_prefix)) {
                found_spp_uuid = this_uuid;
            }
        }

        Log.d(TAG, "found_spp_uuid: " + found_spp_uuid);
        //BluetoothAdapter.getDefaultAdapter().cancelDiscovery();

        return found_spp_uuid;
    }


    public synchronized void connect() throws Exception {
        Log.d(TAG, "connect() start");

        try {
            //m_incoming_buffers = new ConcurrentLinkedQueue<byte[]>();
            m_outgoing_buffers = new LinkedBlockingQueue<>();
            close_gatt();
            try {BluetoothAdapter.getDefaultAdapter().cancelDiscovery();} catch (Exception e) {}
            if (m_ble_mode) {
                connect_ble(m_target_bt_server_dev);
            } else {
                // socket tries, a new socket each, until one connects or connect_retry says no more (R37-1, R39-1)
                final long tries_t0 = System.nanoTime();
                m_audio_retry = connect_evidence.audio_connected(connect_evidence.now()); // the Connecting screen says so from the start
                for (int tries_done = 1; ; tries_done++) {
                    m_bluetooth_socket = null;
                    try {

                        if (m_secure) {
                            Log.d(TAG, "createRfcommSocketToServiceRecord SPP_WELL_KNOWN_UUNID");
                            m_bluetooth_socket = m_target_bt_server_dev.createRfcommSocketToServiceRecord(SPP_WELL_KNOWN_UUNID);
                        } else {
                            Log.d(TAG, "createInsecureRfcommSocketToServiceRecord SPP_WELL_KNOWN_UUNID");
                            m_bluetooth_socket = m_target_bt_server_dev.createInsecureRfcommSocketToServiceRecord(SPP_WELL_KNOWN_UUNID);
                        }

                        if (m_bluetooth_socket == null)
                            throw new Exception("create rfcommsocket failed - got null ret from SPP_WELL_KNOWN_UUNID sock create to dev");
                    } catch (Exception e) {
                        Log.d(TAG, "alternative0 - try connect using well-knwon spp uuid failed - try fetch uuids and connect with found matching spp uuid...");
                        UUID found_spp_uuid = fetch_dev_uuid_with_prefix(SPP_UUID_PREFIX);
                        if (found_spp_uuid == null) {
                            throw new Exception("Failed to find SPP uuid in target bluetooth device (alternative0) - ABORT");
                        }
                        if (m_secure) {
                            Log.d(TAG, "alt0 createRfcommSocketToServiceRecord fetcheduuid");
                            m_bluetooth_socket = m_target_bt_server_dev.createRfcommSocketToServiceRecord(found_spp_uuid);
                        } else {
                            Log.d(TAG, "alt0 createInsecureRfcommSocketToServiceRecord fetcheduuid");
                            m_bluetooth_socket = m_target_bt_server_dev.createInsecureRfcommSocketToServiceRecord(found_spp_uuid);
                        }

                        if (m_bluetooth_socket == null)
                            throw new Exception("create rfcommsocket failed - got null ret from alternative0 sock create to dev");
                    }
                    final BluetoothSocket sock = m_bluetooth_socket;
                    // close() may have read the field before this socket was in it: never connect a
                    // socket nobody will close (not yet connected, it holds nothing)
                    if (closed)
                        throw new Exception("closed while connecting");
                    Log.d(TAG, "calling m_bluetooth_socket.connect() START m_target_bt_server_dev: name: " + m_target_bt_server_dev.getName() + " bdaddr: " + m_target_bt_server_dev.getAddress());
                    try {
                        sock.connect();
                        final connect_evidence.bt up_bt = connect_evidence.now();
                        m_audio_retry = false;
                        Log.d(TAG, connect_evidence.up_line(tries_done, (System.nanoTime() - tries_t0) / 1_000_000L, up_bt));
                        break;
                    } catch (java.io.IOException e) {
                        // asked before each further try: the mode can change mid-connect; unknown = no audio
                        final connect_evidence.bt bt = connect_evidence.now();
                        final boolean audio = connect_evidence.audio_connected(bt);
                        final long gap_ms = connect_retry.gap_ms(audio);
                        final long elapsed_ms = (System.nanoTime() - tries_t0) / 1_000_000L;
                        if (!connect_retry.again(tries_done, closed, elapsed_ms, gap_ms, audio)) {
                            m_audio_retry = false;
                            if (!closed) { // all tries spent: what the next trace needs (R39-2)
                                m_bt_audio = audio;
                                Log.d(TAG, connect_evidence.fail_line(tries_done, elapsed_ms, connect_evidence.prev(dev_key(), System.nanoTime()), bt));
                            }
                            throw e; // the last try's failure is the connect's failure
                        }
                        try {
                            sock.close();
                        } catch (Exception ee) {
                        }
                        m_audio_retry = audio;
                        Log.d(TAG, connect_retry.try_line(tries_done, e, gap_ms, audio));
                        gap_wait(gap_ms);
                        if (closed)
                            throw new Exception("closed while connecting");
                        if (m_rfcomm_to_tcp_callbacks != null)
                            m_rfcomm_to_tcp_callbacks.on_connect_retry(tries_done + 1, audio);
                    }
                }
                if (closed) // close() ran while connect() blocked (Disconnect, the service's connect watchdog)
                    throw new Exception("closed while connecting");
                Log.d(TAG, "calling m_bluetooth_socket.connect() DONE m_target_bt_server_dev: name: " + m_target_bt_server_dev.getName() + " bdaddr: " + m_target_bt_server_dev.getAddress());
                InputStream _bs_is = m_bluetooth_socket.getInputStream();
                closable(_bs_is);
                BufferedInputStream bs_is = new BufferedInputStream(_bs_is);
                closable(bs_is);
                OutputStream bs_os = m_bluetooth_socket.getOutputStream();
                closable(bs_os);

                /*//start thread to read from bluetooth socket to incoming_buffer
                inputstream_to_queue_reader_thread incoming_thread = new inputstream_to_queue_reader_thread(bs_is, m_incoming_buffers);
                closable(incoming_thread);
                incoming_thread.start();*/

                //start thread to read from m_outgoing_buffers to bluetooth socket
                queue_to_outputstream_writer_thread outgoing_thread = new queue_to_outputstream_writer_thread(m_outgoing_buffers, bs_os);
                closable(outgoing_thread);
                outgoing_thread.start();

                try {
                    Thread.sleep(100); //wait to see if threads still alive
                } catch (Exception e) {

                }

                /*if (!incoming_thread.isAlive())
                    throw new Exception("incoming_thread died - not opening client socket...");
                 */

                if (!outgoing_thread.isAlive())
                    throw new Exception("outgoing_thread died - not opening client socket...");

                inputstream_to_queue_reader_thread tmp_sock_is_reader_thread = null;
                queue_to_outputstream_writer_thread tmp_sock_os_writer_thread = null;

                final inputstream_to_queue_reader_thread sock_is_reader_thread = tmp_sock_is_reader_thread;
                final queue_to_outputstream_writer_thread sock_os_writer_thread = tmp_sock_os_writer_thread;


                // told only now: a failure up to here is a connect that failed, and from here the
                // watcher reports the loss (R25-B1: told before the streams, a try that then
                // threw had reported connected with nobody left to report its end)
                if (closed) // close() ends the writer last, after the socket's close: it can still be alive (R26-B1)
                    throw new Exception("closed while connecting");
                m_classic_up_ns = System.nanoTime() | 1; // never 0: 0 = this manager's link was never up
                if (m_rfcomm_to_tcp_callbacks != null)
                    m_rfcomm_to_tcp_callbacks.on_rfcomm_connected();

                //watch bluetooth socket state and both threads above
                m_conn_state_watcher = new Thread() {
                    public void run() {
                        Log.d(TAG, "m_conn_state_watcher "+hashCode()+" start bluetooth socket");
                        // closed by its owner (the service's close()) before the loop ended: that
                        // session is over, and its `closing` guard may already belong to the next one
                        // (R16-C1). Read inside the try: the try-with-resources closes this manager
                        // before the catch runs (UX6-1).
                        boolean owner_closed = false;
                        try (rfcomm_conn_mgr.this) {
                            try {
                            byte[] read_buf = new byte[RFCOMM_READ_BUFF_SIZE];
                            int nread;
                            int n_avail;
                            long last_read_ts = 0;
                            long ts_diff_sum = 0;
                            long ts_diff_n = 0;
                            long read_max = 0;

                            while (m_conn_state_watcher == this) {
                                n_avail = bs_is.available();
                                if (n_avail < 0) {
                                    break;
                                }
                                //if n_avail is 0 then block read for RFCOMM_READ_DEFAULT_BLOCK_LEN else read what is avail that readbuf len can hold
                                final int n_to_read = n_avail == 0 ? RFCOMM_READ_DEFAULT_BLOCK_LEN : Math.min(n_avail, read_buf.length);
                                nread = bs_is.read(read_buf, 0, n_to_read);
                                long now = System.currentTimeMillis();
                                if (last_read_ts == 0) {

                                } else {
                                    long dur_from_last_read = now - last_read_ts;
                                    ts_diff_sum += dur_from_last_read;
                                    ts_diff_n += 1;
                                    if (dur_from_last_read > read_max)
                                        read_max = dur_from_last_read;
                                    long read_avg = ts_diff_sum/ts_diff_n;
                                    //Log.d(TAG, "m_conn_state_watcher "+hashCode()+" bs_is n_avail: "+ n_avail+" n_read: "+nread+" read_buf.length: "+read_buf.length +" n_to_read: "+n_to_read+" read_max: "+read_max+" ms read_avg: "+read_avg+" ms");
                                }
                                last_read_ts = now;
                                if (nread <= 0) {
                                    throw new Exception("read_buf nread <= 0 means disconnected: "+nread);
                                }
                                if (closed)
                                    throw new Exception("closed"); // a read that ended after close(): no longer this session's data
                                try {
                                    deliver_rx(read_buf, nread, 0, m_rfcomm_to_tcp_callbacks, NativeParser::feed_bytes);
                                } catch (Exception e) {
                                    bluetooth_gnss_service.event_fail(TAG, "NativeParser parse read_buff", e); // per read
                                }

                                /*if (!incoming_thread.isAlive())
                                    throw new Exception("bt incoming_thread died");*/

                                if (!outgoing_thread.isAlive())
                                    throw new Exception("bt outgoing_thread died");

                                //Log.d(TAG, "incoming_thread qlen: "+incoming_thread.m_queue.size());
                                //Log.d(TAG, "outgoing_thread qlen: "+outgoing_thread.m_queue.size());

                                if (closed)
                                    throw new Exception("closed");

                                if (sock_is_reader_thread != null && !sock_is_reader_thread.isAlive()) {
                                    if (m_rfcomm_to_tcp_callbacks != null)
                                        m_rfcomm_to_tcp_callbacks.on_rfcomm_disconnected();
                                    throw new Exception("sock_is_reader_thread died");
                                }

                                if (sock_os_writer_thread != null && !sock_os_writer_thread.isAlive()) {
                                    if (m_rfcomm_to_tcp_callbacks != null)
                                        m_rfcomm_to_tcp_callbacks.on_target_tcp_disconnected();
                                    throw new Exception("sock_os_writer_thread died");
                                }

                                if (is_bt_connected() == false) {
                                    throw new Exception("bluetooth device disconnected");
                                }
                            }
                            } finally {
                                owner_closed = closed;
                            }
                        } catch (Exception e) {
                            if (e instanceof InterruptedException) {
                                Log.d(TAG, "rfcomm_to_tcp m_conn_state_watcher ending with signal from close()");
                            } else {
                                Log.d(TAG, "rfcomm_to_tcp m_conn_state_watcher ending with exception: " + Log.getStackTraceString(e));
                                try {
                                    // no "!closed" here: the try-with-resources has closed this manager before
                                    // the catch runs; the service ignores the call during its own close()
                                    if (m_rfcomm_to_tcp_callbacks != null && !owner_closed)
                                        m_rfcomm_to_tcp_callbacks.on_rfcomm_disconnected();
                                } catch (Exception ee) {
                                }
                            }
                        }
                        Log.d(TAG, "m_conn_state_watcher "+hashCode()+" done bluetooth socket");
                    }
                };
                m_conn_state_watcher.start();
            }
            Log.d(TAG, "connect() success");
        } catch (Exception e) {
            Log.d(TAG, "connect() exception: "+Log.getStackTraceString(e));
            close();
            close_closables();
            throw e;
        }
        Log.d(TAG, "connect() done");
    }

    public boolean is_conn_state_watcher_alive()
    {
        return m_conn_state_watcher != null && m_conn_state_watcher.isAlive();
    }


    public boolean is_connected()
    {
        return is_bt_connected();
    }

    public boolean is_bt_connected()
    {
        if (closed)
            return false; // Android may still list the device as GATT-connected (another app, async disconnect)
        try {
            if (m_ble_mode) {
                /*if (1==1)
                return true;
                if (BluetoothGatt.STATE_CONNECTED == m_ble_conn_state)
                    return true;*/
                BluetoothManager bluetoothManager = (BluetoothManager) m_context.getSystemService(Context.BLUETOOTH_SERVICE);
                int connectionState = bluetoothManager.getConnectionState(m_target_bt_server_dev, BluetoothProfile.GATT);
                boolean connected = connectionState == BluetoothProfile.STATE_CONNECTED;
                // a state question writes nothing: the app asks every 2 s (L14-J1); the
                // connect thread and ble_link_lost tell the changes
                return connected;
            } else {
                return m_bluetooth_socket.isConnected();
            }

        } catch (Exception e){
        }
        return false;
    }

    static final int MAX_OUTGOING_BUFFERS = 256;

    public void add_send_buffer(byte[] buffer)
    {
        offer_bounded(m_outgoing_buffers, buffer, MAX_OUTGOING_BUFFERS);
    }

    // ---- helpers, unit tested in test_review_round1 ----

    // BLE link watcher: polls the link each tick, reports loss, closes mgr when done
    static Thread ble_watcher(final Closeable mgr, final java.util.function.BooleanSupplier stopped, final java.util.function.BooleanSupplier connected, final Runnable on_disconnected, final long tick_ms) {
        return new Thread() {
            public void run() {
                // closing mgr belongs to the end of the watch, not to each tick
                try (mgr) {
                    while (true) {
                        Thread.sleep(tick_ms);
                        if (stopped.getAsBoolean())
                            return;
                        if (!connected.getAsBoolean()) {
                            log(TAG, "ble watcher: bluetooth device disconnected");
                            on_disconnected.run();
                            return;
                        }
                    }
                } catch (InterruptedException e) {
                    // close() interrupted us
                } catch (Exception e) {
                    log(TAG, "ble watcher ending with exception: " + Log.getStackTraceString(e));
                }
            }
        };
    }

    // keep the newest corrections; old RTCM is useless and nothing may drain the queue (BLE)
    volatile boolean m_ble_ready = false;
    final java.util.concurrent.atomic.AtomicBoolean m_ble_loss_reported = new java.util.concurrent.atomic.AtomicBoolean(false);

    // BLE link usable: notifications on, connected reported, watcher running, and only
    // then release connect(), which checks the watcher right after waking
    void ble_link_ready(Runnable enable_notifications) {
        if (closed) {
            // a GATT answer after connect() gave up: no session, no wake lock
            ble_connecting_latch.countDown();
            return;
        }
        enable_notifications.run();
        if (m_rfcomm_to_tcp_callbacks != null)
            m_rfcomm_to_tcp_callbacks.on_rfcomm_connected();
        m_conn_state_watcher = ble_watcher(this, () -> closed, () -> is_bt_connected(), this::ble_link_lost, 1_000);
        m_conn_state_watcher.start();
        m_ble_ready = true;
        ble_connecting_latch.countDown();
    }

    // GATT disconnect or watcher: tell the service once (it clears the mock), then close.
    // Silent when we closed it ourselves or the link never came up (connect() reports that).
    void ble_link_lost() {
        boolean report = m_ble_ready && !closed && !m_ble_loss_reported.getAndSet(true);
        if (report && m_rfcomm_to_tcp_callbacks != null) {
            try {
                m_rfcomm_to_tcp_callbacks.on_rfcomm_disconnected();
            } catch (Exception e) {
                log(TAG, "on_rfcomm_disconnected exception: " + Log.getStackTraceString(e));
            }
        }
        close();
    }

    // the oldest buffer goes when the receiver takes no writes; said once per change plus a count
    static void offer_bounded(LinkedBlockingQueue<byte[]> q, byte[] buf, int max) {
        boolean dropped = false;
        while (q.size() >= max) {
            q.poll();
            dropped = true;
        }
        q.add(buf);
        if (dropped)
            Log.repeat(TAG, "rtcm dropped", "rtcm: the receiver takes no writes, " + max + " buffers queued: oldest correction dropped unsent");
        else if (q.size() == 1)
            Log.repeat_reset("rtcm dropped");
    }

    interface parse_fn {
        String feed(byte[] buf, int n, int protocol_hint);
    }

    // one read from the receiver: parse, hand objects to cb
    static void deliver_rx(byte[] buf, int n, int protocol_hint, rfcomm_conn_callbacks cb, parse_fn parse) throws Exception {
        raw_rec.offer(raw_format.RX, protocol_hint, buf, n); // before anything reads it; one volatile read when off
        cb.on_bt_rx(buf, n);
        final rx_tap.state tap = rx_tap.shared; // the Receiver data page; one volatile read when closed
        final boolean tapped = tap.open;
        if (tapped)
            rx_tap.offer(tap, buf, n, protocol_hint, System.nanoTime(), System.currentTimeMillis());
        String json = parse.feed(buf, n, protocol_hint).strip();
        if (json.isEmpty())
            return;
        JSONArray a = new JSONArray(json);
        for (int i = 0; i < a.length(); i++) {
            final JSONObject o = a.getJSONObject(i);
            if (tapped)
                rx_tap.offer_object(tap, o, System.currentTimeMillis());
            cb.on_read_object(o);
        }
    }

    // BLE: the app reads notifications only; nothing is written to the receiver
    @Override
    public boolean takes_writes() {
        return !m_ble_mode;
    }

    public boolean isClosed()
    {
        return closed;
    }


    final java.util.concurrent.atomic.AtomicBoolean m_close_started = new java.util.concurrent.atomic.AtomicBoolean(false);

    // Not synchronized: connect() holds the monitor while it blocks in socket.connect();
    // closing the socket here is what unblocks it. Runs once.
    public void close()
    {
        closed = true;
        synchronized (m_close_started) {
            m_close_started.notifyAll(); // ends the wait between two connect tries
        }
        if (m_close_started.getAndSet(true))
            return;
        log(TAG, "rfcomm_conn_mgr "+hashCode()+" close() start");
        final long up_ns = m_classic_up_ns;
        if (up_ns != 0) { // for the next connect's evidence line (R39-2)
            final long now = System.nanoTime();
            connect_evidence.link_ended(dev_key(), (now - up_ns) / 1_000_000L, now);
        }
        try {
            if (m_context != null && mReceiver != null) {
                m_context.unregisterReceiver(mReceiver);
            }
        } catch (Exception e) {
        }


        try {
            m_conn_state_watcher.interrupt();
            m_conn_state_watcher = null;
        } catch (Exception e) {
        }

        log(TAG, "close bluetoothGatt");
        close_gatt();

        try {
            m_bluetooth_socket.close();
            Log.d(TAG,"m_bluetooth_socket close() done");
        } catch (Exception e) {
        }
        m_bluetooth_socket = null;

        try {
            if (m_tcp_server_sock != null) {
                m_tcp_server_sock.close();
            }
        } catch (Exception e) {
        }
        m_tcp_server_sock = null;

        close_closables();
        log(TAG, "rfcomm_conn_mgr "+hashCode()+" close() done");
    }

    volatile long m_classic_up_ns; // when this manager's Classic link came up, 0 = never
    volatile boolean m_bt_audio; // Bluetooth audio was connected when this connect's tries were spent (R39)
    volatile boolean m_audio_retry; // this connect is trying longer because Bluetooth audio is connected (R39-1)

    // the receiver for connect_evidence: compared only, never logged
    String dev_key()
    {
        try {
            final String a = m_target_bt_server_dev.getAddress();
            return a == null ? "" : a;
        } catch (Throwable tr) {
            return "";
        }
    }

    // The wait between two socket tries: ends at once when close() runs; an interrupt throws.
    // On m_close_started's monitor: tests build the manager without its constructor.
    void gap_wait(long ms) throws InterruptedException
    {
        final long end = System.nanoTime() + ms * 1_000_000L;

        synchronized (m_close_started) {
            while (!closed) {
                final long left = (end - System.nanoTime() + 999_999L) / 1_000_000L; // never short of the gap
                if (left <= 0)
                    break;
                m_close_started.wait(left);
            }
        }
    }

    void closable(Closeable c)
    {
        synchronized (m_cleanup_closables) {
            m_cleanup_closables.add(c);
        }
    }

    // also run by connect()'s catch: close() runs once, and what connect() added after
    // it ran (streams, the writer thread) had nobody left to close it (R27-B1)
    void close_closables()
    {
        final Closeable[] all;

        synchronized (m_cleanup_closables) {
            all = m_cleanup_closables.toArray(new Closeable[0]);
            m_cleanup_closables.clear();
        }
        for (int c = all.length - 1; c >= 0; c--) {
            try {
                all[c].close();
            } catch (Exception e) {
            }
        }
    }


    /////////// ble uart stuff

    boolean m_ble_mode = false;
    private BluetoothGatt bluetoothGatt;
    // Descriptor UUID for enabling notifications
    private static final UUID CLIENT_CHARACTERISTIC_CONFIG_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    // false = the subscription was not even sent (no CCCD, or Android refused the write)
    private boolean enableTxNotifications(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic) {
        // Enable notification locally
        gatt.setCharacteristicNotification(characteristic, true);

        // Write to the descriptor to enable notification on the remote side
        BluetoothGattDescriptor descriptor = characteristic.getDescriptor(CLIENT_CHARACTERISTIC_CONFIG_UUID);
        if (descriptor == null)
            return false;
        descriptor.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
        return gatt.writeDescriptor(descriptor);
    }

    int m_ble_conn_state = BluetoothGatt.STATE_DISCONNECTED;

    void close_gatt()
    {
        ble_battery.reset();
        m_batt_read_ns = 0;
        m_batt_notifying = false;
        if (bluetoothGatt != null) {
            try {
                bluetoothGatt.disconnect();
            } catch (Exception e) {}
            try {
                bluetoothGatt.close();
            } catch (Exception e) {}
        }
        bluetoothGatt = null;
    }

    CountDownLatch ble_connecting_latch;
    final int CONNECT_BLE_TIMEOUT_SECS = 15;
    // the quiet switch of the thread that started this GATT connect (the link's connect thread):
    // the GATT callbacks run on a binder thread and write under it, so a quiet retry stays quiet
    volatile java.util.concurrent.atomic.AtomicBoolean m_gatt_switch = null;

    // runs a GATT callback's body under the link's switch, then puts the binder thread's back
    void on_binder(Runnable body) {
        final java.util.concurrent.atomic.AtomicBoolean link = m_gatt_switch;
        final java.util.concurrent.atomic.AtomicBoolean own = Log.quiet_switch();
        if (link != null)
            Log.restore_quiet(link);
        try {
            body.run();
        } finally {
            Log.restore_quiet(own);
        }
    }

    private void connect_ble(BluetoothDevice device) throws Exception {
        m_gatt_switch = Log.quiet_switch();
        close_gatt();
        ble_connecting_latch = new CountDownLatch(1);
        bluetoothGatt = device.connectGatt(m_context, false, gattCallback);
        boolean success = ble_connecting_latch.await(CONNECT_BLE_TIMEOUT_SECS, TimeUnit.SECONDS);
        if (!success) {
            log(TAG, "connect gatt timed-out");
            close_gatt();
            // a session that never came up: "could not connect", not "lost the connection"
            throw new Exception("the BLE receiver did not answer within " + CONNECT_BLE_TIMEOUT_SECS + " s");
        } else if (!m_ble_ready) {
            // the receiver refused, or has no usable UART service: never came up
            log(TAG, "connect gatt ended without a usable link");
            close_gatt();
            throw new Exception("the BLE receiver did not open a data link");
        } else {
            log(TAG, "connect gatt completed");
        }
    }

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {

        @Override
        public void onConnectionStateChange(@NonNull BluetoothGatt gatt, int status, int newState) {
            on_binder(() -> gatt_state_change(gatt, newState));
        }

        @Override
        public void onServicesDiscovered(@NonNull BluetoothGatt gatt, int status) {
            on_binder(() -> gatt_services(gatt, status));
        }

        @Override
        public void onCharacteristicChanged(@NonNull BluetoothGatt gatt, @NonNull BluetoothGattCharacteristic characteristic) {
            on_binder(() -> {
                gatt_changed(characteristic);
                battery_reread(gatt);
            });
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt gatt, BluetoothGattDescriptor descriptor, int status) {
            // the data notifications are on: GATT is free for the one battery question
            on_binder(() -> battery_step(gatt, descriptor.getCharacteristic().getUuid(), null, status));
        }

        @Override
        public void onCharacteristicRead(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
            on_binder(() -> battery_step(gatt, characteristic.getUuid(), characteristic.getValue(), status));
        }
    };

    // Battery Service of a BLE receiver (ble_battery): asked only after the data link is set
    // up (GATT runs one request at a time), never needed for the link itself. Binder thread.
    volatile long m_batt_read_ns = 0; // monotonic, 0 = never asked
    volatile boolean m_batt_notifying = false;

    // what follows a finished GATT request on characteristic `uuid` (value null = a descriptor write)
    void battery_step(BluetoothGatt gatt, UUID uuid, byte[] value, int status) {
        try {
            if (closed)
                return;
            if (battery_note(uuid, value, status)) {
                // answered: a receiver that can notify changes is asked to, once
                final BluetoothGattCharacteristic c = battery_chrc(gatt);
                if (c != null && !m_batt_notifying && (c.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) {
                    m_batt_notifying = true;
                    if (!enableTxNotifications(gatt, c))
                        m_batt_notifying = false; // no subscription: the 5 min re-read goes on (R3-C3)
                }
            } else if (value == null && ble_battery.LEVEL.equals(uuid)) {
                if (status != BluetoothGatt.GATT_SUCCESS)
                    m_batt_notifying = false; // the receiver refused the subscription
            } else if (value == null && (qstarz_chrc_tx_uuid.equals(uuid) || nus_chrc_tx_uuid.equals(uuid))) {
                battery_read(gatt);
            }
        } catch (Throwable t) {
            bluetooth_gnss_service.event_fail(TAG, "ble battery", t);
        }
    }

    // a read answer or notification of the battery level; true when it was one and was taken
    boolean battery_note(UUID uuid, byte[] value, int status) {
        if (!ble_battery.LEVEL.equals(uuid) || value == null || status != BluetoothGatt.GATT_SUCCESS)
            return false;
        ble_battery.note(value);
        return true;
    }

    BluetoothGattCharacteristic battery_chrc(BluetoothGatt gatt) {
        final BluetoothGattService svc = gatt.getService(ble_battery.SERVICE);
        return svc == null ? null : svc.getCharacteristic(ble_battery.LEVEL);
    }

    void battery_read(BluetoothGatt gatt) {
        final BluetoothGattCharacteristic c = battery_chrc(gatt);
        if (c == null)
            return;
        m_batt_read_ns = System.nanoTime();
        gatt.readCharacteristic(c);
    }

    // a receiver that does not notify its level is asked again every ble_battery.REREAD_NS
    void battery_reread(BluetoothGatt gatt) {
        try {
            if (!closed && ble_battery.reread_due(m_batt_read_ns, System.nanoTime(), m_batt_notifying))
                battery_read(gatt);
        } catch (Throwable t) {
            bluetooth_gnss_service.event_fail(TAG, "ble battery", t);
        }
    }

    void gatt_state_change(BluetoothGatt gatt, int newState) {
        log(TAG, "ble onConnectionStateChange: "+newState);
        m_ble_conn_state = newState;
        if (newState == BluetoothGatt.STATE_CONNECTED) {
            log(TAG, "Connected to GATT server, discovering services...");
            gatt.discoverServices();
        } else if (newState == BluetoothGatt.STATE_DISCONNECTED) {
            ble_connecting_latch.countDown();
            log(TAG, "Disconnected from GATT server");
            ble_link_lost();
        }
    }

    void gatt_services(BluetoothGatt gatt, int status) {
        log("ble onServicesDiscovered() gatt scan status: "+status);
        BluetoothGattCharacteristic tx = null;
        if (status == BluetoothGatt.GATT_SUCCESS) {
            BluetoothGattService service = gatt.getService(nordic_uart_service_uuid);
            if (service != null) {
                // Auto-detect: Qstarz characteristic first, then NUS TX
                tx = service.getCharacteristic(qstarz_chrc_tx_uuid);
                if (tx != null) {
                    log(TAG, "Qstarz TX Characteristic found (6E400004), enabling notifications...");
                } else {
                    tx = service.getCharacteristic(nus_chrc_tx_uuid);
                    if (tx != null)
                        log(TAG, "NUS TX Characteristic found (6E400003), enabling notifications for BLE NMEA...");
                }
            } else {
                log(TAG, "no Nordic UART service on this BLE device");
            }
        }
        if (tx != null) {
            final BluetoothGattCharacteristic chrc = tx;
            ble_link_ready(() -> enableTxNotifications(gatt, chrc)); // releases connect()
        } else {
            log("ble: no usable link (status "+status+") - closing connection");
            close_gatt();
            ble_connecting_latch.countDown(); // connect() sees no watcher and fails
        }
    }

    void gatt_changed(BluetoothGattCharacteristic characteristic) {
        if (closed)
            return; // a notification dispatched before close() ended: no longer this session's data (R17-B4)
        UUID chrcUuid = characteristic.getUuid();
        byte[] data = characteristic.getValue();
        if (battery_note(chrcUuid, data, BluetoothGatt.GATT_SUCCESS))
            return;
        if (data == null) {
            data = new byte[]{};
        }
        int protocolHint;
        if (qstarz_chrc_tx_uuid.equals(chrcUuid)) {
            protocolHint = 1; // QstarzBleChunk
        } else if (nus_chrc_tx_uuid.equals(chrcUuid)) {
            protocolHint = 0; // AutoDetectStream (NMEA)
        } else {
            return; // unknown characteristic, ignore
        }

        try {
            deliver_rx(data, data.length, protocolHint, m_rfcomm_to_tcp_callbacks, NativeParser::feed_bytes);
        } catch (Exception e) {
            bluetooth_gnss_service.event_fail(TAG, "feed_bytes BLE parse", e); // per notification
        }
    }

}
