package com.clearevo.bluetooth_gnss;

import android.content.Intent;

import androidx.annotation.NonNull;

import com.clearevo.libbluetooth_gnss_service.Log;

import io.flutter.embedding.android.FlutterActivity;
import io.flutter.embedding.engine.FlutterEngine;
import io.flutter.plugin.common.BinaryMessenger;
import io.flutter.plugin.common.EventChannel;
import io.flutter.plugin.common.MethodChannel;
import io.flutter.plugins.GeneratedPluginRegistrant;

// The Flutter screen's host (until phase 8): Flutter's channels adapted to app_calls, which answers
// every call, stream, picker and permission; the web screen (web_activity) uses the same class.
public class MainActivity extends FlutterActivity {
    public static final String APPLICATION_ID = app_calls.APPLICATION_ID;
    private static final String ENGINE_METHOD_CHANNEL = "com.clearevo.bluetooth_gnss/engine";
    private static final String ENGINE_EVENTS_CHANNEL = "com.clearevo.bluetooth_gnss/engine_events";
    private static final String SETTINGS_EVENTS_CHANNEL = "com.clearevo.bluetooth_gnss/settings_events";
    public static final String MAIN_ACTIVITY_CLASSNAME = "com.clearevo.bluetooth_gnss.MainActivity";
    static final String TAG = "btgnss_main";

    final app_calls app = new app_calls(this);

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
                    app.engine_listen(events::success);
                    Log.d(TAG, "ENGINE_EVENTS_CHANNEL added listener: " + events + " args: " + args);
                }

                @Override
                public void onCancel(Object args) {
                    app.engine_listen(null);
                    Log.d(TAG, "ENGINE_EVENTS_CHANNEL cancelled listener args: " + args);
                }
            }
        );
        new EventChannel(messenger, SETTINGS_EVENTS_CHANNEL).setStreamHandler(
                new EventChannel.StreamHandler() {
                    @Override
                    public void onListen(Object args, final EventChannel.EventSink events) {
                        app.settings_listen(events::success);
                        Log.d(TAG, "SETTINGS_EVENTS_CHANNEL added listener: " + events);
                    }

                    @Override
                    public void onCancel(Object args) {
                        app.settings_listen(null);
                        Log.d(TAG, "SETTINGS_EVENTS_CHANNEL cancelled listener");
                    }
                }
        );
        new EventChannel(messenger, "com.clearevo.bluetooth_gnss/compass_events").setStreamHandler(
                new EventChannel.StreamHandler() {
                    @Override
                    public void onListen(Object args, final EventChannel.EventSink events) {
                        app.compass_listen(events::success);
                    }

                    @Override
                    public void onCancel(Object args) {
                        app.compass_listen(null);
                    }
                }
        );
        new MethodChannel(messenger, ENGINE_METHOD_CHANNEL)
                .setMethodCallHandler((call, result) -> app.handle(new app_call(call.method, call.arguments), new app_result() {
                    @Override
                    public void success(Object value) {
                        result.success(value);
                    }

                    @Override
                    public void error(String code, String message, Object details) {
                        result.error(code, message, details);
                    }

                    @Override
                    public void notImplemented() {
                        result.notImplemented();
                    }
                }));

        app.create();

        // Handle Tasker/external intent if launched with bluetooth.CONNECT, bluetooth.DISCONNECT, or tasker.MOCK
        app.handleExternalIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        app.handleExternalIntent(intent);
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent resultData) {
        // no super call, as before the move: the pickers' results are app_calls' only
        app.onActivityResult(requestCode, resultCode, resultData);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        app.onRequestPermissionsResult(requestCode, permissions, grantResults);
    }

    @Override
    protected void onStart() {
        Log.d(TAG, "onStart()");
        super.onStart();
        app.on_start();
    }

    @Override
    protected void onStop() {
        Log.d(TAG, "onStop()");
        super.onStop();
        app.on_stop();
    }

    @Override
    protected void onPause() {
        Log.d(TAG, "onPause()");
        app.on_pause();
        super.onPause();
    }

    @Override
    protected void onResume() {
        Log.d(TAG, "onResume()");
        super.onResume();
        app.on_resume();
    }

    @Override
    public void onDestroy() {
        Log.d(TAG, "onDestroy()");
        app.on_destroy(); // answer_pending_picks(): every pick in flight, before the engine goes
        super.onDestroy();
    }
}
