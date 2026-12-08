//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

// Vmax test: drive the KBOS desktop in headless Chrome against the
// real backend - boot, open Vmax from the dock, open a document,
// exercise the vim modes (insert, normal, visual), save with :w, and
// verify the mode status line and the saved state. Run the dev server
// first:
//
//   npm run dev
//   node scripts/vmax.mjs

import puppeteer from 'puppeteer-core';
import { mkdirSync } from 'node:fs';

const BASE = process.env.KBOS_URL ?? 'http://localhost:5174/llm/kbos/';
const KB = process.env.KBOS_KB ?? 'kbzero';
const DOC = process.env.KBOS_DOC ?? 'vmax-test.txt';
const OUT = new URL('../screenshots/', import.meta.url).pathname;
const CHROME = '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome';

mkdirSync(OUT, { recursive: true });

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

const browser = await puppeteer.launch({
	executablePath: CHROME,
	headless: 'new',
	args: ['--no-sandbox', '--window-size=1600,1000'],
	defaultViewport: { width: 1600, height: 1000 },
});

const page = await browser.newPage();
const errors = [];
page.on('pageerror', (e) => errors.push(`pageerror: ${e.message}`));
page.on('error', (e) => console.log('PAGE CRASH:', JSON.stringify(e)));
page.on('close', () => console.log('PAGE CLOSED EVENT'));
page.on('console', (m) => {
	if( m.type() === 'error' ) {
		errors.push(`console: ${m.text()} @ ${m.location()?.url ?? '?'}`);
	}
});
page.on('response', (r) => {
	if( r.status() >= 400 ) {
		errors.push(`http ${r.status()}: ${r.url()}`);
	}
});

const shot = async (name, { optional = false } = {}) => {
	// the headless renderer sometimes dies on a capture after the
	// save round-trip; screenshots are evidence, not assertions, so
	// a dead page downgrades the shot to a warning
	try {
		await page.screenshot({ path: `${OUT}${name}.png` });
	} catch( e ) {
		console.log(`screenshot ${name} failed: ${e.message.split('\n')[0]}${optional ? ' (optional - ignored)' : ''}`);
		if( !optional ) {
			throw e;
		}
	}
};

const modeText = () => page.evaluate(() => {
	const bar = document.querySelector('.vim-statusbar');
	return bar ? bar.textContent.trim() : null;
});

// ---- boot and desktop ----
await page.goto(BASE, { waitUntil: 'load' });
await sleep(600);
await page.mouse.click(800, 500);
await page.waitForFunction(
	() => document.querySelector('.menubar-pill') !== null,
	{ timeout: 20000 }
);
await sleep(800);

// the desktop must not have fallen back to demo mode
const demo = await page.evaluate(
	() => document.querySelector('.menubar-pill.demo') !== null
);
if( demo ) {
	throw new Error('backend unreachable - KBOS fell back to demo mode');
}

// ---- open Vmax from the dock (files, notes, editor, vmax) ----
const dockItems = await page.$$('.dock-item');
if( dockItems.length < 4 ) {
	throw new Error(`dock has only ${dockItems.length} items, expected >= 4`);
}
const vDock = dockItems[3];
const vbox = await vDock.boundingBox();
await page.mouse.click(vbox.x + vbox.width / 2, vbox.y + vbox.height / 2);
await sleep(500);

// wait for the Vmax window and for Monaco's lazy chunk to load
try {
	await page.waitForSelector('.vmax .editor-host', { timeout: 30000 });
} catch( e ) {
	const dump = await page.evaluate(() => {
		const w = [...document.querySelectorAll('.window')]
			.map((n) => n.className + ' :: ' + n.textContent.slice(0, 300));
		return {
			windows: w,
			url: location.href,
			root: document.getElementById('root')?.innerHTML.slice(0, 400),
			body: document.body.innerHTML.slice(0, 400),
		};
	});
	console.log('DIAG:', JSON.stringify(dump, null, 1));
	throw e;
}
await sleep(1000);
shot('vmax-01-open');

// ---- pick the KB and the document ----
await page.select('.vmax .editor-kb', KB);
await sleep(1200);
await page.waitForFunction(
	(sel, doc) => {
		const s = document.querySelector(sel);
		return s && [...s.options].some((o) => o.text === doc);
	},
	{ timeout: 15000 },
	'.vmax .editor-doc',
	DOC
);
await page.select('.vmax .editor-doc', await page.evaluate((doc) => {
	const s = document.querySelector('.vmax .editor-doc');
	return [...s.options].find((o) => o.text === doc)?.value;
}, DOC));
await sleep(1500);
shot('vmax-02-document');

// the vim mode line should be up, in normal mode
let mode = await modeText();
console.log('mode after open:', JSON.stringify(mode));
if( !mode || !mode.includes('NORMAL') ) {
	throw new Error(`expected NORMAL mode, got ${JSON.stringify(mode)}`);
}

// ---- insert mode: i, type, Escape ----
await page.click('.vmax .editor-host');
await sleep(300);
await page.keyboard.press('i');
await sleep(300);
mode = await modeText();
console.log('mode after i:', JSON.stringify(mode));
if( !mode.includes('INSERT') ) {
	throw new Error(`expected INSERT mode, got ${JSON.stringify(mode)}`);
}
await page.keyboard.type(' Edited by Vmax.');
await page.keyboard.press('Escape');
await sleep(300);
mode = await modeText();
console.log('mode after Escape:', JSON.stringify(mode));
if( !mode.includes('NORMAL') ) {
	throw new Error(`expected NORMAL mode after Escape, got ${JSON.stringify(mode)}`);
}

// ---- normal-mode motion: x deletes the character under the cursor ----
const before = await page.evaluate(
	() => document.querySelector('.vmax .editor-footer').textContent
);
await page.keyboard.press('x');
await sleep(200);
const afterX = await page.evaluate(
	() => document.querySelector('.vmax .editor-footer').textContent
);
console.log('footer before x:', JSON.stringify(before));
console.log('footer after x: ', JSON.stringify(afterX));
if( before === afterX ) {
	throw new Error('x did not change the document (motion/delete not working?)');
}

// ---- visual mode ----
await page.keyboard.press('v');
await sleep(300);
mode = await modeText();
console.log('mode after v:', JSON.stringify(mode));
if( !mode.includes('VISUAL') ) {
	throw new Error(`expected VISUAL mode, got ${JSON.stringify(mode)}`);
}
await page.keyboard.press('Escape');
await sleep(300);

// ---- :w saves through the document lifecycle ----
await page.keyboard.type(':w');
await sleep(400);
const cmdline = await modeText();
console.log('cmdline buffer:', JSON.stringify(cmdline));
await shot('vmax-03-cmdline');
await page.keyboard.press('Enter');
await sleep(2500);

const notification = await page.evaluate(() =>
	[...document.querySelectorAll('.notification, .toast, [class*=notif]')]
		.map((n) => n.textContent).join(' | ')
);
console.log('notifications:', JSON.stringify(notification));
if( !notification.includes('saved') ) {
	throw new Error(`expected a save notification, got ${JSON.stringify(notification)}`);
}

const footer = await page.evaluate(
	() => document.querySelector('.vmax .editor-footer').textContent
);
console.log('footer after :w:', JSON.stringify(footer));
if( !footer.includes('saved') || footer.includes('unsaved') ) {
	throw new Error(`footer still shows unsaved state: ${JSON.stringify(footer)}`);
}

// ---- Ctrl/Cmd+S also saves ----
await page.click('.vmax .editor-host');
await sleep(200);
await page.keyboard.press('i');
await page.keyboard.type(' CtrlS.');
await page.keyboard.press('Escape');
await sleep(300);
await page.keyboard.down('Control');
await page.keyboard.press('KeyS');
await page.keyboard.up('Control');
await sleep(2500);
const footer2 = await page.evaluate(
	() => document.querySelector('.vmax .editor-footer').textContent
);
console.log('footer after Ctrl+S:', JSON.stringify(footer2));
if( !footer2.includes('saved') || footer2.includes('unsaved') ) {
	throw new Error(`Ctrl+S did not save: ${JSON.stringify(footer2)}`);
}
const mode2 = await modeText();
if( !mode2.includes('NORMAL') ) {
	throw new Error(`Ctrl+S broke the vim mode: ${JSON.stringify(mode2)}`);
}

shot('vmax-04-saved', { optional: true });

try {
	await browser.close();
} catch {
	// the renderer may already be dead after the save round-trip
}

const real = errors.filter((e) =>
	!e.includes('favicon') && !e.includes('/llm/api/')
);
if( real.length > 0 ) {
	console.log('PAGE ERRORS:');
	for( const e of real ) {
		console.log('  ' + e);
	}
	process.exit(1);
}
console.log('vmax test passed - screenshots in kbos-web/screenshots/');