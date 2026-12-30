// What moves on the screen beside the CSS (index.html :root --move, --ease): the ripple from the finger, the state
// icon's arrival and its pulse, the bar that lifts over a scrolled page. transform / opacity only; nothing moves with
// the phone's "remove animations". Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
const still = window.matchMedia('(prefers-reduced-motion: reduce)');
const PSEUDO = 'pseudoElement' in KeyframeEffect.prototype;
const LANDING = 'cubic-bezier(.05, .7, .1, 1)';
const PULSE_GAP_MS = 900; // a fast receiver pulses like a heart, it does not flicker
const DISC = 100;
const TOUCH_WAIT_MS = 60; // a finger that starts a scroll leaves no ripple

/** @param {Element} e @param {Keyframe[]} frames @param {KeyframeAnimationOptions} o @returns {Animation|null} */
function move(e, frames, o) {
	if (o.pseudoElement && !PSEUDO)
		return null; // Chromium before 84 knows no pseudoElement and would send the whole button flying from under the finger
	return still.matches || document.hidden || e.getClientRects().length === 0 ? null : e.animate(frames, o);
}

const TAPPED = 'button:enabled, summary, #menu nav a';
/** @type {Animation|null} */
let ripple = null;

/** @param {PointerEvent} ev */
function press(ev) {
	const e = ev.target instanceof Element ? /** @type {HTMLElement|null} */ (ev.target.closest(TAPPED)) : null;
	if (!e || ev.button !== 0)
		return;
	const r = e.getBoundingClientRect();
	const x = ev.clientX - r.left, y = ev.clientY - r.top;
	const far = Math.hypot(Math.max(x, r.width - x), Math.max(y, r.height - y)); // to the corner farthest from the finger
	// the disc of index.html (DISC px, round the corner 0, 0), moved and grown by the animation alone: a style written on the
	// control would make it "changed", and a list drawn again under the finger would replace it and lose the tap
	const at = (k) => `translate(${x}px, ${y}px) scale(${far * 2 / DISC * k})`;
	ripple = move(e, [{ transform: at(0.15), opacity: 0 }, { opacity: 0.16, offset: 0.12 }, { transform: at(1), opacity: 0.12, offset: 0.6 }, { transform: at(1), opacity: 0 }],
		{ duration: 450, delay: ev.pointerType === 'touch' ? TOUCH_WAIT_MS : 0, easing: 'cubic-bezier(.2, 0, 0, 1)', pseudoElement: '::after' });
}
document.addEventListener('pointerdown', press, { passive: true });
document.addEventListener('pointercancel', () => ripple && ripple.cancel(), { passive: true }); // it was a scroll

/** Something arrived: the link came up, the state turned good. @param {Element} e */
export function arrive(e) {
	move(e, [{ transform: 'scale(.6)', opacity: 0 }, { transform: 'scale(1)', opacity: 1 }], { duration: 300, easing: LANDING });
}

/** Other content took this place: it comes up into it. @param {Element} e */
export function settle(e) {
	move(e, [{ transform: 'translateY(16px)', opacity: 0 }, { transform: 'none', opacity: 1 }], { duration: 250, easing: LANDING });
}

let lastPulse = -Infinity;
/** One soft ring: a new position came from the receiver and went on to Android. @param {Element} e */
export function pulse(e) {
	const now = performance.now();
	if (now - lastPulse < PULSE_GAP_MS)
		return;
	lastPulse = now;
	move(e, [{ transform: 'scale(1)', opacity: 0.45 }, { transform: 'scale(1.5)', opacity: 0 }], { duration: 550, easing: 'cubic-bezier(0, 0, 0, 1)', pseudoElement: '::after' });
}

// flat at the top, lifted once the page goes under the bar (a 1 px mark at the top of the page, no scroll handler)
const mark = document.getElementById('topmark');
if (mark)
	new IntersectionObserver((l) => {
		document.documentElement.classList.toggle('lifted', !l[l.length - 1].isIntersecting);
	}).observe(mark);
