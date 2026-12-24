// The phone's font size as Android's WebView applies it (text zoom: AwSettings takes the system's font scale): every font
// size and fixed line height grows, boxes and lengths do not. (document.body.style.zoom grows everything.)
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
export async function textZoom(page, k) {
	await page.evaluate((z) => {
		const grow = (v) => v.replace(/([\d.]+)px/g, (_, n) => `${Number(n) * z}px`);
		const walk = (rules) => {
			for (const r of rules) {
				if (r.cssRules && !r.style)
					walk(r.cssRules);
				if (!r.style || r.__z)
					continue;
				r.__z = true;
				for (const p of ['font-size', 'line-height']) {
					const v = r.style.getPropertyValue(p);
					if (/px/.test(v))
						r.style.setProperty(p, grow(v), r.style.getPropertyPriority(p));
				}
			}
		};
		for (const s of document.styleSheets)
			if (!s.href || s.href.startsWith(location.origin))
				walk(s.cssRules);
	}, k);
}
