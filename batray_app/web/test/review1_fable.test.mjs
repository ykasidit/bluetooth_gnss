// Review round 1 (Fable), the Android boundary. Each test fails until its finding is fixed; the reasons are Android's
// own behaviour (AOSP), which no JVM test reaches, so the tests hold the page's side of the fix: the To do list must
// tell the person, before they leave the phone for months, what will end the watch with nobody there.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import { steps } from '../page-logic.js';

const ready = { near: true, bluetooth: true, location: true, battery: true, notify: true, old: false, can_reset: true };
const pack = [{ id: 0, name: 'Bank 1', phase: 'reading' }];

// F1. Android 11+ (and 6-10 through Play services) takes the permissions of an app nobody OPENS for about three months
// away, and Android 12+ also force-stops it ("Pause app activity if unused": PermissionController HibernationPolicy ->
// AppHibernationService.hibernatePackageForUser -> forceStopPackage). A running foreground service is not "use": only a
// visible activity, a tapped notification or another app's bind counts. On Android 12 that ends the watch for good
// (no alarm, no sticky restart after a force stop; BLUETOOTH_CONNECT gone). The shell must report whether the app is
// exempt (API 30+: PackageManager.isAutoRevokeWhitelisted(); older: PackageManagerCompat.getUnusedAppRestrictionsStatus)
// as setup.unused_ok, and the list must offer the switch (Intent.ACTION_AUTO_REVOKE_PERMISSIONS, or
// IntentCompat.createManageUnusedAppRestrictionsIntent).
test('F1: the To do list asks to switch off "remove permissions / pause app if unused"', () => {
  const l = steps({ setup: { ...ready, unused_ok: false }, packs: pack });
  assert.ok(l.some((x) => x.id === 'unused'), `no step for it: ${JSON.stringify(l.map((x) => x.id))}`);
  assert.equal(steps({ setup: { ...ready, unused_ok: true }, packs: pack }).some((x) => x.id === 'unused'), false);
});

// F2. With a PIN, pattern or password on the phone, Android sends BOOT_COMPLETED only after somebody unlocks it once
// (file-based encryption: the app's files, batray.json included, are locked until then; the receiver is not
// directBootAware). So after any restart of the phone (a system update at night, a power cut, a crash) nothing starts
// the watch until a person is at the phone. The shell must report KeyguardManager.isDeviceSecure() as setup.locked,
// and the list must say it.
test('F2: the To do list says that a screen lock keeps the watch from starting after a restart of the phone', () => {
  const l = steps({ setup: { ...ready, unused_ok: true, locked: true }, packs: pack });
  assert.ok(l.some((x) => x.id === 'lock'), `no step for it: ${JSON.stringify(l.map((x) => x.id))}`);
  assert.equal(steps({ setup: { ...ready, unused_ok: true, locked: false }, packs: pack }).some((x) => x.id === 'lock'), false);
});
