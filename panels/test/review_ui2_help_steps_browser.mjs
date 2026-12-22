// UI review round 2 (reviewer Fable) R2-02: Help describes the Setup list as it was before the redesign. Help's step
// 3 says: tap the big button ("Connect to" your receiver, or "Choose receiver and connect"); "If a step of the Setup
// list under it is marked to do, its own button opens the right page." Since the big button does the open step
// itself, the Mock location step (and a blocked Permissions step) has no button of its own, and the big button reads
// "Show me how" / "Open app settings": a person who follows Help looks for a button that is not there. Help and the
// screen must say the same (every word on the Help page is a promise about the screen).
// Run: node test/review_ui2_help_steps_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { review } from './support/review_ui2.mjs';

await review(async ({ check, open }) => {
	for (const [what, flags] of /** @type {[string, Record<string, any>][]} */ ([['the mock location app is not set', { __mockOff: true }], ['Android no longer shows the permission request', { __perm: 'blocked' }]])) {
		const p = await open({ flags });
		const pg = p.page;
		await pg.waitForSelector('#checkrows li');
		const step = await pg.evaluate(() => {
			const todo = [...document.querySelectorAll('#checklist li')].filter((li) => li.querySelector('[role=group]')?.getAttribute('aria-label')?.includes('to do'));
			const li = todo[0];
			const big = /** @type {HTMLElement} */ (document.querySelector('#connect'));
			return li ? { title: (li.querySelector('[role=group]')?.getAttribute('aria-label') || '').slice(0, 60), buttons: [...li.querySelectorAll('button')].filter((b) => b.checkVisibility()).map((b) => (b.textContent || '').trim()),
				big: big.checkVisibility() ? big.innerText.trim() : '' } : null;
		});
		check(step !== null && step.big !== '', `premise, ${what}: a Setup step is marked to do (${step && step.title}) and the big button reads "${step && step.big}"`);
		await p.go('#/help');
		await pg.waitForSelector('#page main p');
		const help = (await pg.locator('#page main').innerText()).replace(/\s+/g, ' ');
		const promisesOwn = /its own button/.test(help);
		const namesBig = !!step && help.includes(`"${step.big}"`);
		check(!!step && (!promisesOwn || step.buttons.length > 0), `${what}: Help says a step marked to do has "its own button"; that step shows ${step ? step.buttons.length : 0} button(s) of its own`);
		check(namesBig || !/tap the big button \(/.test(help), `${what}: Help names the big button's words ("Connect to", "Choose receiver and connect"); the big button reads "${step && step.big}", which Help does not name`);
		await p.close();
	}
});
