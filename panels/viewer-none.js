// What the live viewer leaves out: index.html's import map puts this in the place of the cards that act on the phone
// (html.viewer hides them), of the start steps that write the phone's settings (app-start.js) and, for a reader of
// English, of the Japanese words (220 KB). The app never loads this file.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { Flag } from './sync.js';

export const appReady = new Flag(false);
export function startHooks() {
	appReady.set(true);
}
export const JA_MENU = {};
export const JA_FROM_ELSEWHERE = [];
export const JA_TEXT = {};
export const JA_PHRASES = {};
export function mountRecordingCard() {}
export function mountCorrections() {}
export function mountUbloxCard() {}
