package com.clearevo.bluetooth_gnss;

import static com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service.log;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.location.Location;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.os.Handler;
import android.os.IBinder;
import android.os.Message;
import android.provider.Settings;

import android.widget.Toast;
import android.net.Uri;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.clearevo.libbluetooth_gnss_service.alarm_rules;
import com.clearevo.libbluetooth_gnss_service.alarm_shell;
import com.clearevo.libbluetooth_gnss_service.Log;
import com.clearevo.libbluetooth_gnss_service.ui_text;
import com.clearevo.libbluetooth_gnss_service.experimental;
import com.clearevo.libbluetooth_gnss_service.experimental_store;
import com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service;
import com.clearevo.libbluetooth_gnss_service.ntrip_cfg;
import com.clearevo.libbluetooth_gnss_service.ntrip_conn_mgr;
import com.clearevo.libbluetooth_gnss_service.ntrip_reason;
import com.clearevo.libbluetooth_gnss_service.rfcomm_conn_mgr;
import com.clearevo.libbluetooth_gnss_service.rx_tap;
import com.clearevo.libbluetooth_gnss_service.serial_port;
import com.clearevo.libbluetooth_gnss_service.usb_serial_conn;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import androidx.annotation.NonNull;
import io.flutter.embedding.android.FlutterActivity;
import io.flutter.embedding.engine.FlutterEngine;
import io.flutter.plugin.common.BinaryMessenger;
import io.flutter.plugin.common.MethodChannel;
import io.flutter.plugins.GeneratedPluginRegistrant;
import io.flutter.plugin.common.EventChannel;
import android.content.pm.PermissionInfo;

public class MainActivity extends FlutterActivity {
public static final String APPLICATION_ID = "com.clearevo.bluetooth_gnss";
    private static final String ENGINE_METHOD_CHANNEL = "com.clearevo.bluetooth_gnss/engine";
    private static final String ENGINE_EVENTS_CHANNEL = "com.clearevo.bluetooth_gnss/engine_events";
    private static final String SETTINGS_EVENTS_CHANNEL = "com.clearevo.bluetooth_gnss/settings_events";
    public static final String MAIN_ACTIVITY_CLASSNAME = "com.clearevo.bluetooth_gnss.MainActivity";
    private static final int CHOOSE_FOLDER = 1;
    private static final int RX_SEND_FILE = 2;
    private MethodChannel.Result m_rx_pick_result = null; // the Receiver data page's file pick in flight
    static final String TAG = "btgnss_main";
    EventChannel.EventSink m_events_sink;
    EventChannel.EventSink m_settings_events_sink;
    bluetooth_gnss_service m_service;
    boolean mBound = false;

    Handler m_handler;
    final int MESSAGE_PARAMS_MAP = 0;
    final int MESSAGE_SETTINGS_MAP = 1;
    final int MESSAGE_DEVICE_MESSAGE = 2;

    public static Location lastInternalGNSSLocation;
    boolean internalGNSSLocationSubscribed = false;
    compass_ui_shell m_compass = null; // main thread only

    @Override
    public void configureFlutterEngine(@NonNull FlutterEngine flutterEngine) {
        com.clearevo.libbluetooth_gnss_service.trace_shell.start(getApplicationContext(), "app");
        surface_shell.refresh(getApplicationContext()); // a killed process left its last drawing on the widget

        GeneratedPluginRegistrant.registerWith(flutterEngine);
        BinaryMessenger messenger = flutterEngine.getDartExecutor().getBinaryMessenger();
        new EventChannel(messenger, ENGINE_EVENTS_CHANNEL).setStreamHandler(
            new EventChannel.StreamHandler() {
                @Override
                public void onListen(Object args, final EventChannel.EventSink events) {
                    m_events_sink = events;
                    Log.d(TAG, "ENGINE_EVENTS_CHANNEL added listener: " + events + " args: " + args);
                }

                @Override
                public void onCancel(Object args) {
                    m_events_sink = null;
                    Log.d(TAG, "ENGINE_EVENTS_CHANNEL cancelled listener args: " + args);
                }
            }
        );
        new EventChannel(messenger, SETTINGS_EVENTS_CHANNEL).setStreamHandler(
                new EventChannel.StreamHandler() {
                    @Override
                    public void onListen(Object args, final EventChannel.EventSink events) {
                        m_settings_events_sink = events;
                        Log.d(TAG, "SETTINGS_EVENTS_CHANNEL added listener: " + events);
                    }

                    @Override
                    public void onCancel(Object args) {
                        m_settings_events_sink = null;
                        Log.d(TAG, "SETTINGS_EVENTS_CHANNEL cancelled listener");
                    }
                }
        );
        m_compass = new compass_ui_shell(this);
        new EventChannel(messenger, "com.clearevo.bluetooth_gnss/compass_events").setStreamHandler(m_compass);
        new MethodChannel(flutterEngine.getDartExecutor().getBinaryMessenger(), ENGINE_METHOD_CHANNEL)
                .setMethodCallHandler(
                        (call, result) -> {
                            Object return_success_val = null;
                            try {
                                //Log.d(TAG, "got method call: "+call.method);
                                if (call.method.equals("connect")) {
                                    Log.d(TAG,"MethodChannel method: "+call.method+" args: "+bluetooth_gnss_service.args_for_log(call.arguments()));
                                    HashMap<String, Object> connectArgs = call.arguments();
                                    // service read from this to get args for intent/autostart cases; "open an app" is the person's own start only
                                    Util.queue_connect_args(getApplicationContext(), com.clearevo.libbluetooth_gnss_service.connect_reach.args_to_save(connectArgs)); // written off this thread
                                    surface_shell.refresh(getApplicationContext()); // a first saved receiver: the tap can connect
                                    bluetooth_gnss_service.start_mark(connectArgs); // a Disconnect from here on cancels this start
                                    final Context context = getApplicationContext();
                                    new Thread() {
                                        public void run() {
                                            try {
                                                //getcanonicalname somehow returns null, getname() would return something with $ at the end so wont work to launch the activity from the service notification, so just use a string literal here
                                                Util.connect(context, connectArgs);
                                            } catch (Throwable tr) {
                                                Log.d(TAG, "connect() exception: " + Log.getStackTraceString(tr));
                                            }
                                        }
                                    }.start();
                                    int ret = 0;
                                    Log.d(TAG, "connect() ret: " + ret);
                                    return_success_val = true;
                                } else if (call.method.equals("open_web_ui")) {
                                    // the new screen (phase 4, beta)
                                    startActivity(new Intent(MainActivity.this, web_activity.class));
                                    return_success_val = true;
                                } else if (call.method.equals("get_mountpoint_list")) {
                                    // host, port, user, password, TLS and request version of the profile shown
                                    final ntrip_cfg cfg = ntrip_cfg.from_args(call.arguments());
                                    new Thread() {
                                        public void run() {
                                            ArrayList<String> ret = new ArrayList<String>(); //init with empty list in case get fails
                                            String err = "";
                                            try {
                                                ret = get_mountpoint_list(cfg);
                                                if (ret == null) {
                                                    ret = new ArrayList<String>(); //init with empty list in case get fails - can't push null into concurrenthashmap
                                                }
                                                Log.d(TAG, "get_mountpoint_list: " + ret.size() + " streams");
                                            } catch (Exception e) {
                                                Log.d(TAG, "get_mountpoint_list exception: " + Log.short_stack(e, 6));
                                                err = ntrip_reason.of(e); // the screen's words: the text can carry the host
                                            }
                                            ConcurrentHashMap<String, Object> cbmap = new ConcurrentHashMap<String, Object>();
                                            cbmap.put("callback_error", err);
                                            cbmap.put("callback_src", "get_mountpoint_list");
                                            cbmap.put("callback_payload", ret);
                                            Message msg = m_handler.obtainMessage(MESSAGE_SETTINGS_MAP, cbmap);
                                            msg.sendToTarget();
                                        }
                                    }.start();
                                    return_success_val = 0;
                                } else if (call.method.equals("compass_declination")) {
                                    // screen only: the position is never logged
                                    final Object la = call.argument("lat"), lo = call.argument("lon"), al = call.argument("alt");
                                    return_success_val = compass_ui_shell.declination(
                                            la instanceof Number ? ((Number) la).doubleValue() : Double.NaN,
                                            lo instanceof Number ? ((Number) lo).doubleValue() : Double.NaN,
                                            al instanceof Number ? ((Number) al).doubleValue() : Double.NaN);
                                } else if (call.method.equals("set_app_lang")) {
                                    // the language of notifications and toasts (Settings > Look)
                                    final Object lang = call.argument("lang");
                                    ui_text.save(getApplicationContext(), lang == null ? ui_text.AUTO : lang.toString());
                                    return_success_val = 0;
                                } else if (call.method.equals("set_experimental")) {
                                    // Settings > Experimental features, kept for starts with the app closed (WP13)
                                    final Object on = call.argument("on");
                                    final Object ids = call.argument("ids");
                                    final java.util.Set<String> set = experimental.parse_ids(ids instanceof java.util.List
                                            ? android.text.TextUtils.join(",", (java.util.List<?>) ids) : "");
                                    experimental_store.save(getApplicationContext(), Boolean.TRUE.equals(on), set);
                                    // a running session's part that is now off stops
                                    Util.exp_tell(mBound, m_service, bluetooth_gnss_service.curInstance);
                                    surface_shell.refresh(getApplicationContext()); // the tile / widget tap depends on the switches
                                    return_success_val = 0;
                                } else if (call.method.equals("toast")) {
                                    String msg = call.argument("msg");
                                    toast(msg);
                                    return_success_val = 0;
                                } else if (call.method.equals("setLiveArgs")) {
                                    Util.live_args(getApplicationContext(), mBound, m_service, bluetooth_gnss_service.curInstance, call.arguments());
                                    return_success_val = 0;
                                } else if (call.method.equals("settings_args")) {
                                    // Settings changed: starts from outside the app use it too (R15-B1); no value is logged
                                    // answered when the one writer is done (R16-B1): never a file write on this thread
                                    Util.settings_args(getApplicationContext(), call.arguments(), changed -> m_handler.post(() -> result.success(changed)));
                                    return;
                                } else if (call.method.equals("dlog")) {
                                    Log.d("btgnss_ui", call.argument("msg"));
                                    return_success_val = 0;
                                } else if (call.method.equals("disconnect")) {
                                    try {
                                        Log.d(TAG, "disconnect0");
                                        bluetooth_gnss_service.user_stop(); // a start still on its way is not taken up
                                        // the running service, also while not bound yet (R20-C3, as the Tasker DISCONNECT)
                                        final bluetooth_gnss_service s = Util.state_source(mBound, m_service, bluetooth_gnss_service.curInstance);
                                        if (s != null) {
                                            Log.d(TAG, "disconnect1");
                                            try {
                                                s.alarm_user_stop(); s.stop_auto_reconnect_thread();
                                            } catch (Throwable tr) {}
                                            try {
                                                s.close();
                                            } catch (Throwable tr) {}
                                            return_success_val = true;
                                            Log.d(TAG, "disconnect2");
                                        }
                                        Log.d(TAG, "disconnect3");
                                        Intent intent = new Intent(getApplicationContext(), bluetooth_gnss_service.class);
                                        stopService(intent);
                                        Log.d(TAG, "disconnect4");
                                    } catch (Exception e) {
                                        Log.d(TAG, "disconnect exception: " + Log.getStackTraceString(e));
                                    }
                                    return_success_val = false;
                                } else if (call.method.equals("get_bd_map")) {
                                    return_success_val = get_bd_map(m_handler, getApplicationContext(), this);
                                } else if (call.method.equals("permissions_state")) {
                                    return_success_val = permissions_state();
                                } else if (call.method.equals("request_permissions")) {
                                    check_permissions_not_granted(true);
                                    return_success_val = true;
                                } else if (call.method.equals("open_app_settings")) {
                                    return_success_val = start_settings(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null)));
                                } else if (call.method.equals("battery_optimization_ignored")) {
                                    // the Setup checklist's battery row: true = Android does not restrict us
                                    final android.os.PowerManager pm = (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
                                    return_success_val = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
                                } else if (call.method.equals("open_battery_optimization_settings")) {
                                    // the list page needs no permission; the direct "allow?" request needs
                                    // REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, which Play restricts
                                    return_success_val = start_settings(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                                            || start_settings(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null)));
                                } else if (call.method.equals("usable_bytes")) {
                                    String dir = call.argument("dir");
                                    // getUsableSpace() is 0 for a missing dir: that is "unknown", not "full"
                                    return_success_val = dir == null || !new File(dir).isDirectory() ? -1L : new File(dir).getUsableSpace();
                                } else if (call.method.equals("request_enable_bluetooth")) {
                                    return_success_val = start_settings(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
                                } else if (call.method.equals("open_device_info_settings")) {
                                    return_success_val = start_settings(new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS))
                                            || start_settings(new Intent(Settings.ACTION_SETTINGS));
                                } else if (call.method.equals("dev_options_enabled")) {
                                    return_success_val = Util.dev_options_enabled(getContentResolver());
                                } else if (call.method.equals("device_info")) {
                                    return_success_val = Util.device_info();
                                } else if (call.method.equals("list_usb_devices")) {
                                    return_success_val = usb_serial_conn.list_devices(getApplicationContext());
                                } else if (call.method.equals("list_serial_ports")) {
                                    // the device's /dev/tty* nodes (experimental serial_port); names only
                                    return_success_val = serial_port.list(new java.io.File("/dev").listFiles());
                                } else if (call.method.equals("request_usb_permission")) {
                                    request_usb_permission(call.argument("name"), result);
                                    return; // answered when the user has chosen (or after 60 s)
                                } else if (call.method.equals("ble_scan")) {
                                    if (!m_ble_scanning.compareAndSet(false, true)) {
                                        HashMap<String, Object> busy = new HashMap<>();
                                        busy.put("devices", new ArrayList<>());
                                        busy.put("problem", "A scan is already running.");
                                        result.success(busy);
                                        return;
                                    }
                                    ble_scan.run(getApplicationContext(), m_handler, ble_scan.scan_ms(call.argument("ms")), r -> {
                                        m_ble_scanning.set(false);
                                        result.success(r);
                                    });
                                    return; // answered when the scan ends (at most 15 s)
                                } else if (call.method.equals("list_launchable_apps")) {
                                    // every app's label is read from its package: off this thread (R20-C1)
                                    main_work.run(main_work.live, "apps", this::launchable_apps, new ArrayList<HashMap<String, Object>>(),
                                            v -> m_handler.post(() -> result.success(v)));
                                    return; // answered when the list is made
                                } else if (call.method.equals("pick_demo_file")) {
                                    pick_demo_file(result);
                                    return; // answered when the person has chosen or cancelled
                                } else if (call.method.equals("get_bd_list")) {
                                    return_success_val = get_bd_list(getApplicationContext());
                                } else if (call.method.equals("get_last_end")) {
                                    HashMap<String, Object> m = new HashMap<>();
                                    m.put("reason", bluetooth_gnss_service.g_last_end_reason);
                                    m.put("ts", bluetooth_gnss_service.g_last_end_ts);
                                    return_success_val = m;
                                } else if (call.method.equals("clear_last_end")) {
                                    bluetooth_gnss_service.g_last_end_reason = "";
                                    bluetooth_gnss_service.g_last_end_ts = 0;
                                    return_success_val = true;
                                } else if (call.method.equals("check_permissions_not_granted")) {
                                    List<String> ret = check_permissions_not_granted(false);
                                    if (ret.isEmpty()) {
                                        //all permissions ok - subscribe location now
                                        if (!internalGNSSLocationSubscribed) {
                                            Log.d(TAG, "all perm ok - RealLocationHelper start get TODO");
                                            /*RealLocationHelper.getRealLocation(getApplicationContext(), new RealLocationHelper.LocationCallback() {
                                                @Override
                                                public void onLocationReceived(Location location) {
                                                    Log.e(TAG, "RealLocationHelper onLocationReceived: " + location);
                                                    lastInternalGNSSLocation = location;
                                                }

                                                @Override
                                                public void onLocationError(String message) {
                                                    Log.e(TAG, "RealLocationHelper Error: " + message);
                                                }
                                            });*/
                                            internalGNSSLocationSubscribed = true;
                                        }
                                    }
                                    return_success_val = ret;
                                } else if (call.method.equals("is_bluetooth_on")) {
                                    return_success_val = rfcomm_conn_mgr.is_bluetooth_on();
                                } else if (call.method.equals("is_ntrip_connected")) {
                                    bluetooth_gnss_service s = Util.state_source(mBound, m_service, bluetooth_gnss_service.curInstance);
                                    return_success_val = s != null && s.corrections_up();
                                } else if (call.method.equals("ntrip_status")) {
                                    // every 2 s: writes nothing to the trace
                                    bluetooth_gnss_service s = Util.state_source(mBound, m_service, bluetooth_gnss_service.curInstance);
                                    return_success_val = s == null ? new java.util.HashMap<String, Object>() : s.ntrip_status();
                                } else if (call.method.equals("nmea_out_status")) {
                                    // Output settings, every 2 s while shown: writes nothing to the trace
                                    final java.util.Map<String, Object> st = com.clearevo.libbluetooth_gnss_service.nmea_out.status(com.clearevo.libbluetooth_gnss_service.nmea_out.current());
                                    st.put("extras", new java.util.HashMap<>(bluetooth_gnss_service.g_last_extras));
                                    st.put("extra", com.clearevo.libbluetooth_gnss_service.out_extra.status()); // WP17
                                    return_success_val = st;
                                } else if (call.method.equals("alarm_status")) {
                                    // every 2 s: writes nothing to the trace
                                    return_success_val = alarm_shell.status(Util.state_source(mBound, m_service, bluetooth_gnss_service.curInstance));
                                } else if (call.method.equals("set_alarms")) {
                                    bluetooth_gnss_service s = Util.state_source(mBound, m_service, bluetooth_gnss_service.curInstance);
                                    if (s != null)
                                        s.set_alarms(call.arguments());
                                    Util.update_saved_args(getApplicationContext(), call.arguments(), alarm_rules.ARGS); // boot / Tasker starts
                                    return_success_val = true;
                                } else if (call.method.equals("alarm_silence")) {
                                    bluetooth_gnss_service s = Util.state_source(mBound, m_service, bluetooth_gnss_service.curInstance);
                                    if (s != null)
                                        s.alarm_silence();
                                    return_success_val = s != null;
                                } else if (call.method.equals("pick_geoid_file")) {
                                    pick_geoid_file(result);
                                    return; // answered in onActivityResult
                                } else if (call.method.equals("geoid_info")) {
                                    return_success_val = geoid_map(com.clearevo.libbluetooth_gnss_service.geoid_grid.installed(geoid_dir()));
                                } else if (call.method.equals("geoid_remove")) {
                                    final File f = new File(geoid_dir(), com.clearevo.libbluetooth_gnss_service.geoid_grid.FILE);
                                    return_success_val = !f.exists() || f.delete();
                                    Log.d(TAG, "geoid model: removed");
                                } else if (call.method.equals("pick_track_file")) {
                                    pick_track_file(result);
                                    return; // answered in onActivityResult
                                } else if (call.method.equals("pick_map_file")) {
                                    pick_map_file(result);
                                    return; // answered in onActivityResult
                                } else if (call.method.equals("open_map_file")) {
                                    final Object u = call.argument("uri");
                                    open_map_file(u instanceof String ? (String) u : "", result);
                                    return; // answered when the file's provider has opened it
                                } else if (call.method.equals("pick_settings_file")) {
                                    // also the u-blox card's u-center file (WP20): "what" names it in the log only
                                    pick_settings_file(result, "ublox".equals(call.argument("what")) ? "u-center file" : "settings file");
                                    return; // answered in onActivityResult
                                } else if (call.method.equals("managed_config")) {
                                    result.success(managed_config());
                                    return;
                                } else if (call.method.equals("close_map_file")) {
                                    close_map_file();
                                    result.success(null);
                                    return;
                                } else if (call.method.equals("take_track_import")) {
                                    // a track file opened with or shared to this app, once (WP12)
                                    final HashMap<String, Object> t = m_track_import;
                                    m_track_import = null;
                                    return_success_val = t;
                                } else if (call.method.equals("take_ntrip_import")) {
                                    // an ntrip:// link opened from a QR scanner or a browser, once
                                    final String u = m_ntrip_import;
                                    m_ntrip_import = null;
                                    return_success_val = u;
                                } else if (call.method.equals("get_ntrip_cb_count")) {
                                    // the running service, bound or not (R20-C3)
                                    bluetooth_gnss_service s = Util.state_source(mBound, m_service, bluetooth_gnss_service.curInstance);
                                    return_success_val = s == null ? 0 : s.get_ntrip_cb_count();
                                } else if (call.method.equals("rx_tap_open")) {
                                    rx_tap.open(rx_tap.shared, System.nanoTime());
                                    return_success_val = true;
                                } else if (call.method.equals("rx_tap_close")) {
                                    rx_tap.close(rx_tap.shared);
                                    return_success_val = true;
                                } else if (call.method.equals("rx_tap_poll")) {
                                    bluetooth_gnss_service s = Util.state_source(mBound, m_service, bluetooth_gnss_service.curInstance);
                                    return_success_val = rx_tap.poll_map(rx_tap.poll(rx_tap.shared, System.nanoTime()),
                                            s != null && s.is_bt_connected(), s != null && s.link_takes_writes());
                                } else if (call.method.equals("rx_send")) {
                                    // the bytes are never logged: a command can carry a position
                                    bluetooth_gnss_service s = Util.state_source(mBound, m_service, bluetooth_gnss_service.curInstance);
                                    final Object data = call.argument("data");
                                    final String kind = rx_tap.send_kind(call.argument("kind"));
                                    return_success_val = s == null ? rx_tap.NOT_CONNECTED : s.rx_send(data instanceof byte[] ? (byte[]) data : null, kind);
                                } else if (call.method.equals("rx_log_set")) {
                                    bluetooth_gnss_service s = Util.state_source(mBound, m_service, bluetooth_gnss_service.curInstance);
                                    return_success_val = s != null && s.rx_log_set(Boolean.TRUE.equals(call.argument("on")), call.argument("types"));
                                } else if (call.method.equals("rec_pause")) {
                                    bluetooth_gnss_service s = Util.state_source(mBound, m_service, bluetooth_gnss_service.curInstance);
                                    return_success_val = s != null && s.rec_pause(Boolean.TRUE.equals(call.argument("on")));
                                } else if (call.method.equals("rx_pick_file")) {
                                    if (m_rx_pick_result != null)
                                        m_rx_pick_result.success(null); // an earlier pick the person left
                                    m_rx_pick_result = null;
                                    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                                    intent.setType("*/*");
                                    startActivityForResult(intent, RX_SEND_FILE); // a throw answers false below
                                    m_rx_pick_result = result;
                                    return; // answered in onActivityResult
                                } else if (call.method.equals("is_bt_connected")) {
                                    bluetooth_gnss_service s = Util.state_source(mBound, m_service, bluetooth_gnss_service.curInstance);
                                    return_success_val = s != null && s.is_bt_connected();
                                } else if (call.method.equals("is_conn_thread_alive")) {
                                    bluetooth_gnss_service s = Util.state_source(mBound, m_service, bluetooth_gnss_service.curInstance);
                                    return_success_val = s != null && s.is_trying_bt_connect();
                                } else if (call.method.equals("is_auto_reconnecting")) {
                                    bluetooth_gnss_service s = Util.state_source(mBound, m_service, bluetooth_gnss_service.curInstance);
                                    return_success_val = s != null && s.is_auto_reconnecting();
                                } else if (call.method.equals("session_info")) {
                                    bluetooth_gnss_service s = Util.state_source(mBound, m_service, bluetooth_gnss_service.curInstance);
                                    return_success_val = s == null ? null : s.session_info();
                                } else if (call.method.equals("demo_session")) {
                                    bluetooth_gnss_service s = Util.state_source(mBound, m_service, bluetooth_gnss_service.curInstance);
                                    return_success_val = s == null ? "" : s.demo_session();
                                } else if (call.method.equals("open_phone_settings")) {
                                    return_success_val = open_phone_settings();
                                } else if (call.method.equals("open_phone_developer_settings")) {
                                    return_success_val = open_phone_developer_settings();
                                } else if (call.method.equals("open_phone_blueooth_settings")) {
                                    return_success_val = open_phone_bluetooth_settings();
                                } else if (call.method.equals("open_phone_location_settings")) {
                                    return_success_val = open_phone_location_settings();
                                } else if (call.method.equals("clear_trace_file")) {
                                    return_success_val = Log.clearTraceFile(getApplicationContext());
                                } else if (call.method.equals("set_log_uri")) {
                                    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                                    // Optionally, specify a URI for the directory that should be opened in
                                    // the system file picker when it loads.
                                    //intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, Do);
                                    startActivityForResult(intent, CHOOSE_FOLDER);
                                    return_success_val = true;
                                } else if (call.method.equals("get_log_dir")) {
                                    File log_dir = Log.getLogsDir(getApplicationContext());
                                    if (log_dir == null) {
                                        return_success_val = "";
                                    } else {
                                        return_success_val = log_dir.getAbsolutePath();
                                    }
                                } else if (call.method.equals("is_write_enabled")) {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                        /*android 11 - no need writ ext storage perm*/
                                        return_success_val = true;
                                    } else if (ContextCompat.checkSelfPermission(getApplicationContext(), Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
                                        return_success_val = true;
                                    } else {
                                        Log.d(TAG, "is_write_enabled check write permission not granted yet so requesting permission now");
                                        Toast.makeText(getApplicationContext(), ui_text.t("BluetoothGNSS needs external storage write permissions to log data - please allow..."), Toast.LENGTH_LONG).show();
                                        new Thread() {
                                            public void run() {
                                                try {
                                                    Thread.sleep(1000);
                                                } catch (Exception e) {
                                                }
                                                m_handler.post(
                                                        new Runnable() {
                                                            @Override
                                                            public void run() {
                                                                ActivityCompat.requestPermissions(MainActivity.this, new String[]{
                                                                        Manifest.permission.WRITE_EXTERNAL_STORAGE
                                                                }, 2);
                                                            }
                                                        }
                                                );
                                            }
                                        }.start();
                                        return_success_val = false;
                                    }
                                } else if (call.method.equals("is_mock_location_enabled")) {
                                    return_success_val = bluetooth_gnss_service.is_mock_location_enabled(getApplicationContext(), android.os.Process.myUid(), APPLICATION_ID);
                                } else if (call.method.equals("is_location_enabled")) {

                                    Log.d(TAG, "is_location_enabled 0");
                                    // approximate (COARSE only) is enough: the service mocks, it does not read the location
                                    if (ContextCompat.checkSelfPermission(getApplicationContext(), Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                                            ContextCompat.checkSelfPermission(getApplicationContext(), Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                                    ) {

                                        Log.d(TAG, "is_location_enabled check locaiton permission already granted");

                                        if (call.method.equals("is_location_enabled")) {
                                            return_success_val = bluetooth_gnss_service.is_location_enabled(getApplicationContext());
                                        } else if (call.method.equals("is_mock_location_enabled")) {
                                            return_success_val = bluetooth_gnss_service.is_mock_location_enabled(getApplicationContext(), android.os.Process.myUid(), APPLICATION_ID);
                                        }
                                    } else {
                                        Log.d(TAG, "is_location_enabled check locaiton permission not granted yet so requesting permission now");
                                        Toast.makeText(getApplicationContext(), ui_text.t("BluetoothGNSS needs to check location settings - please allow..."), Toast.LENGTH_LONG).show();

                                        new Thread() {
                                            public void run() {
                                                try {
                                                    Thread.sleep(1000);
                                                } catch (Exception e) {
                                                }
                                                m_handler.post(
                                                        new Runnable() {
                                                            @Override
                                                            public void run() {
                                                                ActivityCompat.requestPermissions(MainActivity.this, new String[]{
                                                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                                                        Manifest.permission.ACCESS_COARSE_LOCATION,
                                                                }, 1);
                                                            }
                                                        }
                                                );
                                            }
                                        }.start();
                                        return_success_val = false;
                                    }

                                } else if (call.method.equals("is_coarse_location_enabled")) {

                                    if (
                                            ContextCompat.checkSelfPermission(getApplicationContext(), Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                                    ) {

                                        //Log.d(TAG, "is_coarse_location_enabled check locaiton permission already granted");
                                        return_success_val = true;
                                    } else {
                                        Log.d(TAG, "is_coarse_location_enabled check locaiton permission not granted yet so requesting permission now");
                                        Toast.makeText(getApplicationContext(), ui_text.t("BluetoothGNSS needs to check coarse location settings - please allow..."), Toast.LENGTH_LONG).show();

                                        new Thread() {
                                            public void run() {
                                                try {
                                                    Thread.sleep(1000);
                                                } catch (Exception e) {
                                                }
                                                m_handler.post(
                                                        new Runnable() {
                                                            @Override
                                                            public void run() {
                                                                ActivityCompat.requestPermissions(MainActivity.this, new String[]{
                                                                        Manifest.permission.ACCESS_COARSE_LOCATION,
                                                                }, 1);
                                                            }
                                                        }
                                                );
                                            }
                                        }.start();
                                        return_success_val = false;
                                    }

                                } else {
                                    result.notImplemented();
                                    return; // answered: a second answer throws "Reply already submitted"
                                }
                            } catch (Throwable tr) {
                                // a question the app asks every 2 s can fail every 2 s: once, then counted
                                Log.repeat(TAG, "handler " + call.method + " " + tr.getClass().getSimpleName(),
                                        "WARNING: exception in mainactivity handler: " + call.method + " exception: " + Log.short_stack(tr, 6));
                            }
                            if (return_success_val != null) {
                                result.success(return_success_val);
                            } else {
                                // "nothing" is the everyday answer of the NULL_IS_AN_ANSWER methods: no line (R19-C1)
                                if (!java.util.Arrays.asList(NULL_IS_AN_ANSWER).contains(call.method))
                                    Log.repeat(TAG, "handler no value " + call.method, "WARNING: return_success_val not set in mainactivity handler: " + call.method);
                                result.success(false);
                            }
                        }
                );

        create();

        // Handle Tasker/external intent if launched with bluetooth.CONNECT, bluetooth.DISCONNECT, or tasker.MOCK
        handleExternalIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleExternalIntent(intent);
    }

    // methods whose handler sets no value when there is nothing to tell (nothing opened with the
    // app, no session, no geoid model); the first two are asked every 2 s
    static final String[] NULL_IS_AN_ANSWER = {"take_ntrip_import", "take_track_import", "session_info", "geoid_info"};

    // an ntrip:// link this activity was opened with, until Dart takes it (never logged: it can hold a password)
    volatile String m_ntrip_import = null;
    // a track file opened with or shared to this app, copied for the map, until Dart takes it (WP12)
    volatile HashMap<String, Object> m_track_import = null;

    private void handleExternalIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (action == null) return;

        final Uri track = track_intent_uri(intent);
        if (track != null) {
            Log.d(TAG, "handleExternalIntent: a track file for the map"); // never its name
            intent.setAction(null);
            intent.setData(null);
            new Thread(() -> m_track_import = import_track(track), "track_import").start();
            return;
        }

        if (Intent.ACTION_VIEW.equals(action) && intent.getData() != null && "ntrip".equalsIgnoreCase(intent.getData().getScheme())) {
            Log.d(TAG, "handleExternalIntent: a corrections profile link (asks before it is saved)");
            m_ntrip_import = intent.getDataString();
            intent.setAction(null);
            intent.setData(null);
            return;
        }

        if ("bluetooth.CONNECT".equals(action) || "tasker.MOCK".equals(action)) {
            Log.d(TAG, "handleExternalIntent: action=" + action);
            try {
                final HashMap<String, Object> connectArgs = Util.load_last_connect_args(getApplicationContext());

                // Apply config overrides from intent extras (for bluetooth.CONNECT)
                if ("bluetooth.CONNECT".equals(action)) {
                    final Bundle extras = intent.getExtras();
                    if (extras != null) {
                        final String configStr = extras.getString("config");
                        if (configStr != null && !configStr.isEmpty()) {
                            try {
                                Util.apply_connect_overrides(connectArgs, new org.json.JSONObject(configStr));
                            } catch (Exception e) {
                                Log.d(TAG, "handleExternalIntent config override exception: " + Log.config_error_text(e));
                            }
                        }
                    }
                }

                bluetooth_gnss_service.start_mark(connectArgs);
                final Context context = getApplicationContext();
                new Thread() {
                    public void run() {
                        try {
                            Util.connect(context, connectArgs);
                        } catch (Throwable tr) {
                            Log.d(TAG, "handleExternalIntent connect exception: " + Log.getStackTraceString(tr));
                        }
                    }
                }.start();
            } catch (Exception e) {
                Log.d(TAG, "handleExternalIntent exception: " + Log.getStackTraceString(e));
            }
            // Clear the action so it doesn't re-trigger on config changes
            intent.setAction(null);
        } else if ("bluetooth.DISCONNECT".equals(action)) {
            Log.d(TAG, "handleExternalIntent: disconnect");
            bluetooth_gnss_service.user_stop();
            try {
                // also while not bound yet (the app was in the background: onStart's bind lands later)
                final bluetooth_gnss_service s = Util.state_source(mBound, m_service, bluetooth_gnss_service.curInstance);
                if (s != null) {
                    try { s.alarm_user_stop(); s.stop_auto_reconnect_thread(); } catch (Throwable tr) {}
                    try { s.close(); } catch (Throwable tr) {}
                }
                Intent serviceIntent = new Intent(getApplicationContext(), bluetooth_gnss_service.class);
                stopService(serviceIntent);
            } catch (Exception e) {
                Log.d(TAG, "handleExternalIntent disconnect exception: " + Log.getStackTraceString(e));
            }
            intent.setAction(null);
        }
    }


    @Override
    public void onActivityResult(int requestCode, int resultCode,
                                 Intent resultData) {
        if (requestCode == PICK_DEMO_FILE) {
            demo_file_picked(resultCode, resultData);
            return;
        }
        if (requestCode == PICK_SETTINGS_FILE) {
            settings_file_picked(resultCode, resultData);
            return;
        }
        if (requestCode == PICK_MAP_FILE) {
            map_file_picked(resultCode, resultData);
            return;
        }
        if (requestCode == PICK_GEOID_FILE) {
            final MethodChannel.Result r = m_geoid_pick;
            m_geoid_pick = null;
            if (r == null)
                return;
            final Uri uri = resultCode == RESULT_OK && resultData != null ? resultData.getData() : null;
            if (uri == null) {
                r.success(null);
                return;
            }
            final Handler main = new Handler(getMainLooper());
            new Thread(() -> {
                final HashMap<String, Object> m = import_geoid(uri);
                main.post(() -> r.success(m));
            }, "geoid_import").start();
            return;
        }
        if (requestCode == PICK_TRACK_FILE) {
            final MethodChannel.Result r = m_track_pick;
            m_track_pick = null;
            if (r == null)
                return;
            final Uri uri = resultCode == RESULT_OK && resultData != null ? resultData.getData() : null;
            if (uri == null) {
                r.success(null);
                return;
            }
            final Handler main = new Handler(getMainLooper());
            new Thread(() -> {
                final HashMap<String, Object> m = import_track(uri);
                main.post(() -> r.success(m));
            }, "track_import").start();
            return;
        }
        if (requestCode == RX_SEND_FILE) {
            final MethodChannel.Result r = m_rx_pick_result;
            m_rx_pick_result = null;
            if (r == null)
                return;
            final Uri uri = resultCode == RESULT_OK && resultData != null ? resultData.getData() : null;
            if (uri == null) {
                r.success(null);
                return;
            }
            // read off the main thread; the answer goes back on it
            new Thread(() -> {
                String name = "";
                java.util.Map<String, Object> ans;
                try (android.database.Cursor c = getContentResolver().query(uri, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                    if (c != null && c.moveToFirst())
                        name = c.getString(0);
                } catch (Throwable tr) {
                    // the name is only shown; the bytes are what matters
                }
                try {
                    ans = rx_file_pick.result(name, getContentResolver().openInputStream(uri));
                } catch (Throwable tr) {
                    ans = rx_file_pick.result(name, null);
                }
                if (ans.containsKey("error"))
                    Log.d(TAG, "receiver data: the picked file was not read (" + ans.get("error") + ")");
                final java.util.Map<String, Object> fin = ans;
                m_handler.post(() -> r.success(fin));
            }, "rx_file_pick").start();
            return;
        }
        if (requestCode == CHOOSE_FOLDER) {
            Context context = getApplicationContext();
            Log.d(TAG, "activity result choose folder");
            String uri_str = "";
            if (resultCode == this.RESULT_OK) {
                if (resultData != null) {
                    Uri uri = resultData.getData();
                    uri_str = uri.toString();
                    if (uri_str != null && context != null) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                            getContext().getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                        }

                        ConcurrentHashMap<String, Object> cbmap = new ConcurrentHashMap<String, Object>();
                        cbmap.put("callback_src", "set_log_uri");
                        cbmap.put("callback_payload", uri_str);
                        Message msg = m_handler.obtainMessage(MESSAGE_SETTINGS_MAP, cbmap);
                        msg.sendToTarget();
                        String umsg = "Logging callback ok: a folder was chosen";
                        Log.d(TAG, umsg);
                    }
                }
            } else {
                //Log.d(TAG, "choose_folder not ok so disable log uri: " + log_uri_pref_key);
                ConcurrentHashMap<String, Object> cbmap = new ConcurrentHashMap<String, Object>();
                cbmap.put("callback_src", "set_log_uri");
                cbmap.put("callback_payload", "");
                Message msg = m_handler.obtainMessage(MESSAGE_SETTINGS_MAP, cbmap);
                msg.sendToTarget();
                String umsg = "Logging callback not ok: no folder chosen";
                Log.d(TAG, umsg);
            }
        }
    }

    public void create() {
        Log.d(TAG, "create()");
        m_handler = new Handler(getMainLooper()) {
            @Override
            public void handleMessage(Message inputMessage) {
                if (inputMessage.what == MESSAGE_PARAMS_MAP || inputMessage.what == MESSAGE_DEVICE_MESSAGE) {
                    try {
                        if (mBound == false || m_events_sink == null) {
                            //Log.d(TAG, "mBound == false || m_events_sink == null so not delivering params_map");
                        } else {
                            Object params_map = inputMessage.obj;
                            if (params_map instanceof HashMap) {
                                if (inputMessage.what == MESSAGE_DEVICE_MESSAGE) {
                                    ((HashMap)params_map).put("is_dev_msg_map", true);
                                } else {
                                    //dont put
                                    ((HashMap)params_map).remove("is_dev_msg_map");
                                }
                                /*
                        PREVENT BELOW: try clone the hashmap...
                        D/btgnss_mainactvty(15208): handlemessage exception: java.util.ConcurrentModificationException
D/btgnss_mainactvty(15208): 	at java.util.HashMap$HashIterator.nextNode(HashMap.java:1441)
D/btgnss_mainactvty(15208): 	at java.util.HashMap$EntryIterator.next(HashMap.java:1475)
D/btgnss_mainactvty(15208): 	at java.util.HashMap$EntryIterator.next(HashMap.java:1473)
D/btgnss_mainactvty(15208): 	at io.flutter.plugin.common.StandardMessageCodec.writeValue(StandardMessageCodec.java:289)
D/btgnss_mainactvty(15208): 	at io.flutter.plugin.common.StandardMethodCodec.encodeSuccessEnvelope(StandardMethodCodec.java:57)
D/btgnss_mainactvty(15208): 	at io.flutter.plugin.common.EventChannel$IncomingStreamRequestHandler$EventSinkImplementation.success(EventChannel.java:226)
D/btgnss_mainactvty(15208): 	at com.clearevo.bluetooth_gnss.MainActivity$1.handleMessage(MainActivity.java:64)
                        * */
                                //params_map = ((HashMap) params_map).clone();
                                //Log.d(TAG, "cloned HashMap to prevent ConcurrentModificationException...");
                            }

                            m_events_sink.success(params_map);
                            //Log.d(TAG, "mainactivity sent "+((inputMessage.what == MESSAGE_PARAMS_MAP)?"params_map: "+params_map:"dev_msg"));

                        }
                    } catch (Exception e) {
                        bluetooth_gnss_service.event_fail(TAG, "handlemessage MESSAGE_PARAMS_MAP", e); // per event
                    }
                } else if (inputMessage.what == MESSAGE_SETTINGS_MAP) {
                    Log.d(TAG, "mainactivity handler got settings map");
                    try {
                        if (m_settings_events_sink == null) {
                            Log.d(TAG, "m_settings_events_sink == null so not delivering params_map");
                        } else {
                            Object params_map = inputMessage.obj;
                            m_settings_events_sink.success(params_map);
                        }
                    } catch (Exception e) {
                        bluetooth_gnss_service.event_fail(TAG, "handlemessage MESSAGE_SETTINGS_MAP", e);
                    }
                }
            }
        };
    }



    public ArrayList<String> get_mountpoint_list(ntrip_cfg cfg) throws Exception {
        ArrayList<String> ret = null;
        ntrip_conn_mgr mgr = null;
        try {
            if (cfg.port < 0)
                throw new Exception("invalid port");
            mgr = new ntrip_conn_mgr(cfg, "", null);
            ret = mgr.get_mount_point_list();
        } finally {
            if (mgr != null) {
                try {
                    mgr.close();
                } catch (Exception e) {
                }
            }
        }
        return ret;
    }

    public boolean open_phone_settings() {
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
            return true;
        } catch (Exception e) {
            Log.d(TAG, "launch phone settings activity exception: " + Log.getStackTraceString(e));
        }
        return false;
    }

    public boolean open_phone_bluetooth_settings() {
        try {
            startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
            return true;
        } catch (Exception e) {
            Log.d(TAG, "launch phone settings activity exception: " + Log.getStackTraceString(e));
        }
        return false;
    }

    public boolean open_phone_location_settings() {
        try {
            startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
            return true;
        } catch (Exception e) {
            Log.d(TAG, "launch phone settings activity exception: " + Log.getStackTraceString(e));
        }
        return false;
    }

    public boolean open_phone_developer_settings() {
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
            return true;
        } catch (Exception e) {
            Log.d(TAG, "launch phone settings activity exception: " + Log.getStackTraceString(e));
        }
        return false;
    }

    public void onPositionUpdate(HashMap<String, Object> params_map) {
        //Log.d(TAG, "mainactivity onPositionUpdate()");
        try {
            Message msg = m_handler.obtainMessage(MESSAGE_PARAMS_MAP, params_map);
            msg.sendToTarget();
        } catch (Exception e) {
            bluetooth_gnss_service.event_fail(TAG, "on_updated_nmea_params sink update", e); // per event
        }
    }

    public void onDeviceMessage(String type, HashMap<String, Object> message_map) {
        try {
            message_map.put("type", type);
            Message msg = m_handler.obtainMessage(MESSAGE_DEVICE_MESSAGE, message_map);
            msg.sendToTarget();
        } catch (Exception e) {
            bluetooth_gnss_service.event_fail(TAG, "device message sink update", e); // per message
        }
    }

    public void toast(String msg) {
        toast(msg, m_handler, getApplicationContext());
    }

    public static void toast(String msg, Handler handler, Context context) {
        handler.post(
                new Runnable() {
                    @Override
                    public void run() {
                        try {
                            Toast.makeText(context, ui_text.t(msg), Toast.LENGTH_LONG).show();
                        } catch (Exception e) {
                            Log.d(TAG, "toast exception: " + Log.getStackTraceString(e));
                        }
                    }
                }
        );
    }

    public void stop_service_if_not_connected() {
        if (mBound && m_service != null && m_service.is_bt_connected()) {
            Log.d(TAG, "Bluetooth GNSS running in background");
        } else {
            Intent intent = new Intent(getApplicationContext(), bluetooth_gnss_service.class);
            stopService(intent);
        }
    }

    @Override
    public void onDestroy() {
        Log.d(TAG, "onDestroy()");
        answer_pending_picks();
        close_map_file(); // also: an open still on its way is closed when it lands
        super.onDestroy();
    }

    // a pick in flight when the activity goes is answered "nothing chosen" (R20-C2): its result
    // comes to the next activity, which does not have the question
    void answer_pending_picks() {
        final MethodChannel.Result[] pending = {m_rx_pick_result, m_settings_pick, m_map_pick, m_track_pick, m_geoid_pick, m_demo_pick};
        m_rx_pick_result = null;
        m_settings_pick = null;
        m_map_pick = null;
        m_track_pick = null;
        m_geoid_pick = null;
        m_demo_pick = null;
        for (MethodChannel.Result r : pending) {
            if (r == null)
                continue;
            try {
                r.success(null);
            } catch (Throwable tr) {
                // the engine is already gone
            }
        }
    }

    static final String ACTION_USB_PERMISSION = APPLICATION_ID + ".USB_PERMISSION";
    static final long USB_PERMISSION_WAIT_MS = 60_000;

    // USB source (beta): only an activity can ask; the service opens what was allowed here.
    // Replies true/false to Dart once the system dialog is answered, false after 60 s.
    void request_usb_permission(final String name, final MethodChannel.Result result) {
        final Context ctx = getApplicationContext();
        final android.hardware.usb.UsbManager m = (android.hardware.usb.UsbManager) ctx.getSystemService(Context.USB_SERVICE);
        final android.hardware.usb.UsbDevice dev = (name == null || name.trim().isEmpty()) ? null : usb_serial_conn.find(m, name, -1, -1);
        if (dev == null) {
            log(TAG, "request_usb_permission: device not attached");
            result.success(false);
            return;
        }
        if (m.hasPermission(dev)) {
            result.success(true);
            return;
        }
        final java.util.concurrent.CountDownLatch answered = new java.util.concurrent.CountDownLatch(1);
        final java.util.concurrent.atomic.AtomicBoolean granted = new java.util.concurrent.atomic.AtomicBoolean(false);
        final android.content.BroadcastReceiver r = new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                if (!ACTION_USB_PERMISSION.equals(i.getAction()))
                    return;
                @SuppressWarnings("deprecation")
                android.hardware.usb.UsbDevice d = i.getParcelableExtra(android.hardware.usb.UsbManager.EXTRA_DEVICE);
                if (d != null && !dev.getDeviceName().equals(d.getDeviceName()))
                    return;
                granted.set(i.getBooleanExtra(android.hardware.usb.UsbManager.EXTRA_PERMISSION_GRANTED, false));
                answered.countDown();
            }
        };
        final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        try {
            ContextCompat.registerReceiver(ctx, r, new android.content.IntentFilter(ACTION_USB_PERMISSION), ContextCompat.RECEIVER_NOT_EXPORTED);
            // explicit (package set) and mutable: the system adds the device and the answer
            Intent pi_intent = new Intent(ACTION_USB_PERMISSION).setPackage(ctx.getPackageName());
            android.app.PendingIntent pi = android.app.PendingIntent.getBroadcast(ctx, 0, pi_intent,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? android.app.PendingIntent.FLAG_MUTABLE : 0));
            m.requestPermission(dev, pi);
        } catch (Throwable tr) {
            log(TAG, "request_usb_permission failed: " + tr);
            try {
                ctx.unregisterReceiver(r);
            } catch (Throwable tr2) {
                // was not registered
            }
            result.success(false);
            return;
        }
        log(TAG, "request_usb_permission: asked");
        new Thread(() -> {
            boolean ok = false;
            try {
                if (answered.await(USB_PERMISSION_WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS))
                    ok = granted.get() || m.hasPermission(dev);
                else
                    log(TAG, "request_usb_permission: no answer in 60 s");
            } catch (InterruptedException e) {
                // reply false
            }
            try {
                ctx.unregisterReceiver(r);
            } catch (Throwable tr) {
                // already gone
            }
            final boolean answer = ok;
            log(TAG, "request_usb_permission: granted=" + answer);
            main.post(() -> result.success(answer));
        }, "usb_permission").start();
    }

    @Override
    protected void onStart() {
        Log.d(TAG, "onStart()");
        super.onStart();
        // Bind to LocalService
        Intent intent = new Intent(this, bluetooth_gnss_service.class);
        bindService(intent, connection, Context.BIND_AUTO_CREATE);
    }


    @Override
    protected void onStop() {
        Log.d(TAG, "onStop()");
        super.onStop();
        // unbindService() does not call onServiceDisconnected: drop the callback ourselves,
        // or the service keeps building and posting UI messages for a stopped activity
        if (m_service != null)
            m_service.set_callback(null);
        unbindService(connection);
        mBound = false;

    }

    // the app has a visible, resumed window: Android 10+ lets it start another app's activity then
    public static volatile boolean g_in_front = false;
    final java.util.concurrent.atomic.AtomicBoolean m_ble_scanning = new java.util.concurrent.atomic.AtomicBoolean(false);
    static final int PICK_DEMO_FILE = 3; // 1 CHOOSE_FOLDER, 2 RX_SEND_FILE
    static final int PICK_TRACK_FILE = 4;
    static final int PICK_MAP_FILE = 5;
    static final int PICK_SETTINGS_FILE = 6;
    static final int SETTINGS_FILE_MAX = 1024 * 1024; // as lib/settings_file.dart settingsFileMaxBytes
    MethodChannel.Result m_settings_pick = null; // main thread only

    // the person picks a settings file to import (WP19); answers {text}, {error: too_big|unreadable} or null
    String m_settings_pick_what = "settings file"; // main thread only

    void pick_settings_file(MethodChannel.Result result, String what) {
        if (m_settings_pick != null)
            m_settings_pick.success(null); // an older pick that never came back
        m_settings_pick = result;
        m_settings_pick_what = what;
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            startActivityForResult(i, PICK_SETTINGS_FILE);
        } catch (Throwable tr) {
            Log.d(TAG, "pick_settings_file: no file picker: " + tr.getClass().getSimpleName());
            m_settings_pick = null;
            result.success(null);
        }
    }

    void settings_file_picked(int resultCode, Intent data) {
        final MethodChannel.Result r = m_settings_pick;
        m_settings_pick = null;
        if (r == null)
            return;
        final Uri uri = resultCode == RESULT_OK && data != null ? data.getData() : null;
        if (uri == null) {
            r.success(null);
            return;
        }
        final Handler main = new Handler(getMainLooper());
        final String what = m_settings_pick_what;
        new Thread(() -> {
            final HashMap<String, Object> m = new HashMap<>();
            try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                final byte[] b = in == null ? null : com.clearevo.libbluetooth_gnss_service.settings_io.read_capped(in, SETTINGS_FILE_MAX);
                if (b == null)
                    m.put("error", "too_big");
                else
                    m.put("text", new String(b, java.nio.charset.StandardCharsets.UTF_8));
            } catch (Throwable tr) {
                Log.d(TAG, what + ": not read (" + tr.getClass().getSimpleName() + ")"); // never the name
                m.put("error", "unreadable");
            }
            main.post(() -> r.success(m));
        }, "settings_import").start();
    }

    // the device manager's managed configuration (RestrictionsManager), as plain values for Dart
    HashMap<String, Object> managed_config() {
        try {
            final android.content.RestrictionsManager rm = (android.content.RestrictionsManager) getSystemService(Context.RESTRICTIONS_SERVICE);
            return rm == null ? new HashMap<>() : com.clearevo.libbluetooth_gnss_service.settings_io.bundle_values(rm.getApplicationRestrictions());
        } catch (Throwable tr) {
            Log.d(TAG, "managed config: not read (" + tr.getClass().getSimpleName() + ")");
            return new HashMap<>();
        }
    }
    MethodChannel.Result m_map_pick = null; // main thread only
    android.os.ParcelFileDescriptor m_map_pfd = null; // main thread only: the offline map file, read in place by Dart

    // the person picks an offline map file (MBTiles / PMTiles, WP19); answers {uri, name} or null
    void pick_map_file(MethodChannel.Result result) {
        if (m_map_pick != null)
            m_map_pick.success(null); // an older pick that never came back
        m_map_pick = result;
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            startActivityForResult(i, PICK_MAP_FILE);
        } catch (Throwable tr) {
            Log.d(TAG, "pick_map_file: no file picker: " + tr.getClass().getSimpleName());
            m_map_pick = null;
            result.success(null);
        }
    }

    void map_file_picked(int resultCode, Intent data) {
        final MethodChannel.Result r = m_map_pick;
        m_map_pick = null;
        if (r == null)
            return;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            r.success(null);
            return;
        }
        final Uri uri = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Throwable tr) {
            Log.d(TAG, "map file: no lasting permission (" + tr.getClass().getSimpleName() + ")");
        }
        Log.d(TAG, "map file: chosen"); // never the name or the path
        final android.content.ContentResolver cr = getContentResolver();
        main_work.run(main_work.live, "map_name", () -> uri_and_name(cr, uri), uri_and_name(null, uri),
                m -> m_handler.post(() -> r.success(m)));
    }

    // {uri, name} of a picked file; the name is asked of the file's provider (off the main thread, R20-C1)
    static HashMap<String, Object> uri_and_name(android.content.ContentResolver cr, Uri uri) {
        String name = "";
        if (cr != null) {
            try (android.database.Cursor c = cr.query(uri, new String[] {android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst())
                    name = c.getString(0);
            } catch (Throwable tr) {
                // no name: the screen says "a file you chose"
            }
        }
        final HashMap<String, Object> m = new HashMap<>();
        m.put("uri", uri.toString());
        m.put("name", name == null ? "" : name);
        return m;
    }

    // keeps one descriptor open for the map file; Dart reads it through /proc/self/fd (no copy of a GB file)
    // The provider opens it off the main thread (R20-C1: a cloud provider fetches the file first).
    void open_map_file(String u, MethodChannel.Result result) {
        close_map_file();
        if (u.isEmpty()) {
            result.success(null);
            return;
        }
        final int gen = m_map_gen;
        final android.content.ContentResolver cr = getContentResolver();
        main_work.<android.os.ParcelFileDescriptor>run(main_work.live, "map_file",
                () -> cr.openFileDescriptor(Uri.parse(u), "r"), null,
                pfd -> m_handler.post(() -> result.success(map_file_opened(pfd, gen))));
    }

    // main thread: keeps the descriptor unless another file was opened or this one closed meanwhile
    HashMap<String, Object> map_file_opened(android.os.ParcelFileDescriptor pfd, int gen) {
        if (pfd == null) {
            Log.d(TAG, "map file: not opened");
            return null;
        }
        if (gen != m_map_gen) {
            try {
                pfd.close();
            } catch (Throwable tr) {
                // already closed
            }
            return null;
        }
        m_map_pfd = pfd;
        final HashMap<String, Object> m = new HashMap<>();
        m.put("path", "/proc/self/fd/" + pfd.getFd());
        m.put("size", pfd.getStatSize()); // -1 when the provider does not say
        return m;
    }

    int m_map_gen = 0; // main thread only: counts opens and closes

    void close_map_file() {
        m_map_gen++;
        final android.os.ParcelFileDescriptor p = m_map_pfd;
        m_map_pfd = null;
        if (p == null)
            return;
        try {
            p.close();
        } catch (Throwable tr) {
            // already closed
        }
    }
    MethodChannel.Result m_track_pick = null; // main thread only
    static final int PICK_GEOID_FILE = 18; // WP18; 5 and 6 are WP19's, 7..17 left for other pickers
    MethodChannel.Result m_geoid_pick = null; // main thread only

    File geoid_dir() {
        return new File(getFilesDir(), com.clearevo.libbluetooth_gnss_service.geoid_grid.DIR);
    }

    static HashMap<String, Object> geoid_map(com.clearevo.libbluetooth_gnss_service.geoid_grid.header h) {
        if (h == null)
            return null;
        final HashMap<String, Object> m = new HashMap<>();
        m.put("rows", h.rows);
        m.put("cols", h.cols);
        m.put("lat0", h.lat0);
        m.put("lon0", h.lon0);
        m.put("dlat", h.dlat);
        m.put("dlon", h.dlon);
        m.put("global", h.global);
        return m;
    }

    // the person picks a geoid model (GTX); answered {rows, cols, ...}, {error}, or null (cancelled)
    void pick_geoid_file(MethodChannel.Result result) {
        if (m_geoid_pick != null)
            m_geoid_pick.success(null);
        m_geoid_pick = result;
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            startActivityForResult(i, PICK_GEOID_FILE);
        } catch (Throwable tr) {
            Log.d(TAG, "pick_geoid_file: no file picker: " + tr.getClass().getSimpleName());
            m_geoid_pick = null;
            result.success(null);
        }
    }

    // off the main thread; the trace gets the grid size, never the file's name
    HashMap<String, Object> import_geoid(Uri uri) {
        final String[] why = new String[1];
        com.clearevo.libbluetooth_gnss_service.geoid_grid.header h = null;
        try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
            h = com.clearevo.libbluetooth_gnss_service.geoid_grid.install(in, geoid_dir(), why);
        } catch (Throwable tr) {
            why[0] = "unreadable";
        }
        if (h == null) {
            Log.d(TAG, "geoid model: import refused: " + why[0]);
            final HashMap<String, Object> m = new HashMap<>();
            m.put("error", why[0] == null ? "unreadable" : why[0]);
            return m;
        }
        Log.d(TAG, "geoid model: imported, " + com.clearevo.libbluetooth_gnss_service.geoid_grid.for_log(h));
        return geoid_map(h);
    }

    // the person picks a track file for the map (WP12); answers {path, name}, {error}, or null
    void pick_track_file(MethodChannel.Result result) {
        if (m_track_pick != null)
            m_track_pick.success(null); // an older pick that never came back
        m_track_pick = result;
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            startActivityForResult(i, PICK_TRACK_FILE);
        } catch (Throwable tr) {
            Log.d(TAG, "pick_track_file: no file picker: " + tr.getClass().getSimpleName());
            m_track_pick = null;
            result.success(null);
        }
    }

    // a VIEW of a file or a SEND of one stream: the track file's address, else null
    static Uri track_intent_uri(Intent intent) {
        final String a = intent.getAction();
        if (Intent.ACTION_VIEW.equals(a)) {
            final Uri u = intent.getData();
            return u != null && ("content".equalsIgnoreCase(u.getScheme()) || "file".equalsIgnoreCase(u.getScheme())) ? u : null;
        }
        if (Intent.ACTION_SEND.equals(a)) {
            try {
                final Object o = intent.getParcelableExtra(Intent.EXTRA_STREAM);
                return o instanceof Uri ? (Uri) o : null;
            } catch (Throwable tr) {
                return null;
            }
        }
        return null;
    }

    // copies a track file into the cache for the map (off the main thread); {path, name} or {error}
    HashMap<String, Object> import_track(Uri uri) {
        final HashMap<String, Object> m = new HashMap<>();
        String name = "";
        try (android.database.Cursor c = getContentResolver().query(uri, new String[] {android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst())
                name = c.getString(0);
        } catch (Throwable tr) {
            // no name: the format comes from the first bytes
        }
        if (name == null || name.isEmpty())
            name = uri.getLastPathSegment() == null ? "" : uri.getLastPathSegment();
        name = com.clearevo.libbluetooth_gnss_service.track_import.safe_name(name);
        try {
            final File dir = new File(getCacheDir(), com.clearevo.libbluetooth_gnss_service.track_import.DIR);
            if (!dir.isDirectory() && !dir.mkdirs())
                throw new java.io.IOException("no cache folder");
            final File dst = com.clearevo.libbluetooth_gnss_service.track_import.dest(dir, name, System.currentTimeMillis());
            try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null)
                    throw new java.io.IOException("no stream");
                if (!com.clearevo.libbluetooth_gnss_service.track_import.copy_bounded(in, dst, com.clearevo.libbluetooth_gnss_service.track_import.MAX_BYTES)) {
                    Log.d(TAG, "track import: larger than the cap");
                    m.put("error", "too_big");
                    return m;
                }
            }
            com.clearevo.libbluetooth_gnss_service.track_import.prune(dir, com.clearevo.libbluetooth_gnss_service.track_import.KEEP);
            Log.d(TAG, "track import: copied " + dst.length() + " bytes"); // never the name or the path
            m.put("path", dst.getAbsolutePath());
            m.put("name", name);
        } catch (Throwable tr) {
            Log.d(TAG, "track import: failed: " + tr.getClass().getSimpleName());
            m.put("error", "unreadable");
        }
        return m;
    }
    static final int MAX_LAUNCHABLE_APPS = 500;
    MethodChannel.Result m_demo_pick = null; // main thread only

    @Override
    protected void onPause() {
        Log.d(TAG, "onPause()");
        g_in_front = false;
        if (m_compass != null)
            m_compass.pause();
        super.onPause();
    }

    @Override
    protected void onResume() {
        Log.d(TAG, "onResume()");
        super.onResume();
        g_in_front = true;
        if (m_compass != null)
            m_compass.resume();
    }

    // launchable apps for "Open an app after connecting": package and label, by label
    List<HashMap<String, Object>> launchable_apps() {
        final PackageManager pm = getPackageManager();
        final Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        final List<HashMap<String, Object>> out = new ArrayList<>();
        final java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (android.content.pm.ResolveInfo ri : pm.queryIntentActivities(main, 0)) {
            final String pkg = ri.activityInfo == null ? null : ri.activityInfo.packageName;
            if (pkg == null || pkg.equals(getPackageName()) || !seen.add(pkg) || out.size() >= MAX_LAUNCHABLE_APPS)
                continue;
            HashMap<String, Object> e = new HashMap<>();
            e.put("package", pkg);
            e.put("label", String.valueOf(ri.loadLabel(pm)));
            out.add(e);
        }
        out.sort((a, b) -> String.valueOf(a.get("label")).compareToIgnoreCase(String.valueOf(b.get("label"))));
        Log.d(TAG, "launchable apps: " + out.size());
        return out;
    }

    // the person picks an NMEA file for the DEMO source; answers {uri, name} or null
    void pick_demo_file(MethodChannel.Result result) {
        if (m_demo_pick != null)
            m_demo_pick.success(null); // an older pick that never came back
        m_demo_pick = result;
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            startActivityForResult(i, PICK_DEMO_FILE);
        } catch (Throwable tr) {
            Log.d(TAG, "pick_demo_file: no file picker: " + tr.getClass().getSimpleName());
            m_demo_pick = null;
            result.success(null);
        }
    }

    void demo_file_picked(int resultCode, Intent data) {
        final MethodChannel.Result r = m_demo_pick;
        m_demo_pick = null;
        if (r == null)
            return;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            Log.d(TAG, "demo file: none chosen");
            r.success(null);
            return;
        }
        final Uri uri = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Throwable tr) {
            Log.d(TAG, "demo file: no lasting permission (" + tr.getClass().getSimpleName() + ")");
        }
        Log.d(TAG, "demo file: chosen"); // never the name or the path
        final android.content.ContentResolver cr = getContentResolver();
        main_work.run(main_work.live, "demo_name", () -> uri_and_name(cr, uri), uri_and_name(null, uri),
                m -> m_handler.post(() -> r.success(m)));
    }

    /**
     * Defines callbacks for service binding, passed to bindService()
     */
    private ServiceConnection connection = new ServiceConnection() {

        @Override
        public void onServiceConnected(ComponentName className,
                                       IBinder service) {

            Log.d(TAG, "onServiceConnected()");

            // We've bound to LocalService, cast the IBinder and get LocalService instance
            bluetooth_gnss_service.LocalBinder binder = (bluetooth_gnss_service.LocalBinder) service;
            m_service = binder.getService();
            mBound = true;
            m_service.set_callback(MainActivity.this);
        }

        @Override
        public void onServiceDisconnected(ComponentName arg0) {
            Log.d(TAG, "onServiceDisconnected()");
            mBound = false;
            m_service.set_callback(null);
        }
    };

    List<String> askedPermissions = new ArrayList<>();

    boolean m_asked_required = false;
    final HashMap<String, Boolean> m_rationale_before = new HashMap<>();
    long m_perm_asked_at = 0;
    // decided from the dialog's answer, not by the poll (the poll runs while the dialog is up)
    boolean m_perm_blocked = false;

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != 1)
            return;
        final long answer_ms = SystemClock.elapsedRealtime() - m_perm_asked_at;
        boolean blocked = false;
        for (int i = 0; i < permissions.length && i < grantResults.length; i++) {
            final boolean denied = grantResults[i] != PackageManager.PERMISSION_GRANTED;
            final Boolean before = m_rationale_before.get(permissions[i]);
            final boolean after = ActivityCompat.shouldShowRequestPermissionRationale(this, permissions[i]);
            if (Util.perm_blocked(denied, before != null && before, after, answer_ms))
                blocked = true;
        }
        m_perm_blocked = blocked;
        Log.d(TAG, "permission answer after " + answer_ms + " ms, blocked: " + blocked);
    }

    // missing required permissions, and whether Android will no longer show its dialog for them
    HashMap<String, Object> permissions_state() {
        List<String> missing = check_permissions_not_granted(false);
        final boolean blocked = m_perm_blocked && !missing.isEmpty();
        HashMap<String, Object> m = new HashMap<>();
        m.put("missing", missing);
        m.put("asked", m_asked_required);
        m.put("blocked", blocked);
        return m;
    }

    boolean start_settings(Intent intent) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            return true;
        } catch (Exception e) {
            Log.d(TAG, "start_settings " + intent.getAction() + " failed: " + e);
        }
        return false;
    }

    // ask: show the system dialog now (only after the user tapped Allow)
    public List<String> check_permissions_not_granted(boolean ask_now)
    {
            //check/ask manifest permissions
            PackageInfo info = null;
            try {
                info = getApplicationContext().getPackageManager().getPackageInfo(getApplicationContext().getPackageName(), PackageManager.GET_PERMISSIONS);
            } catch (PackageManager.NameNotFoundException e) { /* */ }
            List<String> needed = new ArrayList<>();
            if (info != null && info.requestedPermissions != null && info.requestedPermissionsFlags != null) {
                for (int i = 0; i < info.requestedPermissions.length; i++) {
                    int flags = info.requestedPermissionsFlags[i];
                    if ((flags & PackageInfo.REQUESTED_PERMISSION_GRANTED) == 0) {
                        needed.add(info.requestedPermissions[i]);
                    }
                }
            }
            List<String> notGrantedPermission = getNotGrantedPermissions(getApplicationContext(), needed);
            boolean coarse = ContextCompat.checkSelfPermission(getApplicationContext(), Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
            // only what the service needs blocks Connect; optional ones are asked once per run
            List<String> required = Util.required_missing(notGrantedPermission, coarse);
            if (!ask_now)
                return required;
            m_asked_required = m_asked_required || !required.isEmpty();
            List<String> ask = new ArrayList<>(required);
            for (String p : notGrantedPermission) {
                if (!required.contains(p) && !askedPermissions.contains(p)) {
                    ask.add(p);
                    askedPermissions.add(p);
                }
            }
        Log.d(TAG, "should ask manifest perm notGrantedPermission: " + Arrays.toString(notGrantedPermission.toArray()) + " required: " + required);
            if (!ask.isEmpty()) {
                Log.d(TAG, "ask now perm: " + Arrays.toString(ask.toArray()));
                String[] perm_array = ask.toArray(new String[ask.size()]);
                m_handler.post(new Runnable() {
                    @Override
                    public void run() {
                        m_rationale_before.clear();
                        for (String p : perm_array)
                            m_rationale_before.put(p, ActivityCompat.shouldShowRequestPermissionRationale(MainActivity.this, p));
                        m_perm_asked_at = SystemClock.elapsedRealtime();
                        ActivityCompat.requestPermissions(MainActivity.this, perm_array, 1);
                    }
                });
            }
            return required;
    }

    boolean isRequestingPermission = false;

    public List<String> getNotGrantedPermissions(Context context, List<String> needed_ori) {
        PackageManager pm = context.getPackageManager();
        List<String> needed = new ArrayList<>(needed_ori); // Copy for mutation
        List<String> filtered = new ArrayList<>();

        for (String perm : needed) {
            try {
                // Check if permission is declared in manifest
                PackageInfo info = pm.getPackageInfo(context.getPackageName(), PackageManager.GET_PERMISSIONS);
                String[] declaredPerms = info.requestedPermissions;
                if (declaredPerms == null || !Arrays.asList(declaredPerms).contains(perm)) {
                    // Permission not in manifest, cannot be granted
                    continue;
                }

                // Check if permission is already granted
                if (ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED) {
                    continue;
                }

                // Check if system will prompt (true = can prompt, false = system silently denies)
                if (ActivityCompat.shouldShowRequestPermissionRationale((Activity) MainActivity.this, perm)
                        || !isPermissionNotAlwaysRequired(perm)) {
                    filtered.add(perm);
                }

            } catch (PackageManager.NameNotFoundException e) {
                log("getNotGrantedPermissions: exception: "+e); // Defensive
            }
        }

        return filtered;
    }

    public static final List<String> NOT_ALWAYS_REQUIRED_PERMISSIONS = Arrays.asList(new String[] {
            "android.permission.ACCESS_MOCK_LOCATION",
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
    });

    private boolean isPermissionNotAlwaysRequired(String permission) {
        try {
            if (NOT_ALWAYS_REQUIRED_PERMISSIONS.contains(permission))
                return true;
            PermissionInfo info = getApplicationContext().getPackageManager().getPermissionInfo(permission, 0);
            return (info.protectionLevel & PermissionInfo.PROTECTION_FLAG_PRIVILEGED) != 0
                    || (info.protectionLevel & PermissionInfo.PROTECTION_FLAG_SYSTEM) != 0;
        } catch (PackageManager.NameNotFoundException e) {
            return true; // Treat unknown permissions as system-level (can't be granted)
        }
    }



    // paired devices with what helps sort receivers first; the address is never shown in full
    @SuppressLint("MissingPermission")
    public static ArrayList<HashMap<String, Object>> get_bd_list(Context context) {
        ArrayList<HashMap<String, Object>> ret = new ArrayList<>();
        try {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null || !adapter.isEnabled())
                return ret;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    && ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
                return ret;
            for (BluetoothDevice d : adapter.getBondedDevices()) {
                String addr = d.getAddress();
                if (addr == null)
                    continue;
                HashMap<String, Object> m = new HashMap<>();
                m.put("addr", addr);
                m.put("name", d.getName() == null ? addr : d.getName());
                int major = -1;
                try {
                    if (d.getBluetoothClass() != null)
                        major = d.getBluetoothClass().getMajorDeviceClass();
                } catch (Throwable tr) { /* unknown class sorts as other */ }
                m.put("major_class", major);
                boolean spp = false;
                try {
                    android.os.ParcelUuid[] u = d.getUuids(); // cached, may be null
                    if (u != null)
                        for (android.os.ParcelUuid x : u)
                            if (x != null && "00001101-0000-1000-8000-00805f9b34fb".equalsIgnoreCase(x.toString()))
                                spp = true;
                } catch (Throwable tr) { /* sort only */ }
                m.put("spp", spp);
                m.put("type", d.getType());
                ret.add(m);
            }
        } catch (Exception e) {
            Log.d(TAG, "get_bd_list exception: " + Log.getStackTraceString(e));
        }
        return ret;
    }

    @SuppressLint("MissingPermission")
    public static HashMap<String, String> get_bd_map(Handler handler, Context context, Activity activity) {
        HashMap<String, String> ret = new HashMap<String, String>();
        try {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            // Check if Bluetooth is enabled
            if (!adapter.isEnabled()) {
                return ret;
            }
            if (adapter != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT)
                            != PackageManager.PERMISSION_GRANTED) {
                        ActivityCompat.requestPermissions(activity,
                                new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 2);
                        return ret;
                    }
                }
                Set<BluetoothDevice> bonded_devs = adapter.getBondedDevices();
                for (BluetoothDevice bonded_dev : bonded_devs) {
                    String bname = bonded_dev.getName();
                    String bdaddr = bonded_dev.getAddress();
                    if (bdaddr == null)
                        continue;
                    if (bname == null)
                        bname = bdaddr;
                    ret.put(bdaddr, bname);
                }
            }
        } catch (Exception e) {
            // the service asks on every reconnect pass: the same failure is counted (L13-J1)
            Log.repeat(TAG, "get_bd_map: " + e.getClass().getSimpleName(), "get_bd_map exception: " + Log.short_stack(e, 6));
        }

        return ret;
    }


}