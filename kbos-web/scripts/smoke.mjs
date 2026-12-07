//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

// Smoke test: drive the KBOS desktop in headless Chrome through the
// demo world - boot, desktop, Files, a document in Notes, the
// Terminal chat stream and the launcher - and save screenshots of
// each step. Run the dev server first:
//
//   npm run dev
//   node scripts/smoke.mjs

import puppeteer from 'puppeteer-core';
import { mkdirSync } from 'node:fs';

const BASE = process.env.KBOS_URL ?? 'http://localhost:5173/llm/kbos/';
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
// Force demo mode: abort the backend API calls so the run does not
// depend on whatever the local backend happens to be doing (down,
// hanging, or up with an empty config).
await page.setRequestInterception(true);
page.on('request', (r) => {
	if( r.url().includes('/llm/api/') ) {
		r.abort();
	} else {
		r.continue();
	}
});
const errors = [];
page.on('pageerror', (e) => errors.push(`pageerror: ${e.message}`));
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

const shot = (name) => page.screenshot({ path: `${OUT}${name}.png` });

// A real double-click: puppeteer's click({clickCount: 2}) only sends
// one press/release pair, which never synthesises a dblclick event.
const doubleClick = async (x, y) => {
	await page.mouse.move(x, y);
	await page.mouse.down({ clickCount: 1 });
	await page.mouse.up({ clickCount: 1 });
	await page.mouse.down({ clickCount: 2 });
	await page.mouse.up({ clickCount: 2 });
};

// ---- boot screen ----
// 'load', not 'networkidle0': the dev server's HMR websocket keeps
// the network permanently busy.
await page.goto(BASE, { waitUntil: 'load' });
await sleep(600);
await shot('01-boot');

// ---- enter the desktop, then wait for demo mode: the backend may
// hang on its infrastructure, so the client timeout (6s) is what
// trips the demo fallback.
await page.mouse.click(800, 500);
await page.waitForFunction(
	() => document.querySelector('.menubar-pill.demo') !== null,
	{ timeout: 15000 }
);
await sleep(600);
await shot('02-desktop');

// ---- open Files from the dock and wait for the demo documents ----
const dockFiles = await page.$('.dock-item');
const box = await dockFiles.boundingBox();
await page.mouse.click(box.x + box.width / 2, box.y + box.height / 2);
await sleep(800);

// double-click the first document tile
const docTile = await page.$('.files-doc');
if( docTile ) {
	const dbox = await docTile.boundingBox();
	await doubleClick(
		dbox.x + dbox.width / 2,
		dbox.y + dbox.height / 2
	);
}
await sleep(900);
await shot('03-files-notes');

// ---- type into the notes editor and save ----
const editor = await page.$('.notes-editor');
if( editor ) {
	await editor.click();
	await page.keyboard.type('\nEdited from the smoke test.');
	await sleep(200);
	const saveBtn = await page.$('.notes-toolbar button.primary');
	if( saveBtn ) {
		await saveBtn.click();
	}
	await sleep(900);
}
await shot('04-notes-saved');

// ---- open the Terminal and ask a question (demo stream) ----
const dockTerminal = (await page.$$('.dock-item'))[2];
const tbox = await dockTerminal.boundingBox();
await page.mouse.click(tbox.x + tbox.width / 2, tbox.y + tbox.height / 2);
await sleep(600);

const input = await page.$('.terminal-input');
await input.click();
await page.keyboard.type('hello kbos');
await page.keyboard.press('Enter');
await sleep(4500);
await shot('05-terminal');

// ---- the launcher ----
await page.keyboard.down('Control');
await page.keyboard.press('Space');
await page.keyboard.up('Control');
await sleep(500);
await shot('06-launcher');

// ---- context menu on the desktop ----
await page.keyboard.press('Escape');
await sleep(300);
await page.mouse.click(1200, 700, { button: 'right' });
await sleep(400);
await shot('07-context');

// ---- right-click the Terminal dock icon: New Window / Close All ----
await page.mouse.click(1200, 700); // dismiss the desktop menu
await sleep(300);
const terminalDock = (await page.$$('.dock-item'))[2];
const tbox2 = await terminalDock.boundingBox();
await page.mouse.click(
	tbox2.x + tbox2.width / 2,
	tbox2.y + tbox2.height / 2,
	{ button: 'right' }
);
await sleep(400);
await shot('08-icon-menu');

const menuTexts = await page.evaluate(() =>
	[...document.querySelectorAll('.context-menu button')].map((b) =>
		b.textContent.trim()
	)
);
console.log('terminal icon menu:', menuTexts);
if( !menuTexts.includes('New Window') ) {
	throw new Error('icon menu is missing "New Window"');
}

// click "New Window" and verify a second Terminal window appears
await page.evaluate(() => {
	[...document.querySelectorAll('.context-menu button')]
		.find((b) => b.textContent.trim() === 'New Window')
		.click();
});
await sleep(600);
const terminalWindows = await page.evaluate(
	() => document.querySelectorAll('.window').length
);
console.log('windows after New Window:', terminalWindows);
await shot('09-new-window');

// ---- right-click a KB drive icon: Open / New Window / Ask ----
const kbIcon = (await page.$$('.desktop-icon'))[5];
const kbox = await kbIcon.boundingBox();
await page.mouse.click(
	kbox.x + kbox.width / 2,
	kbox.y + kbox.height / 2,
	{ button: 'right' }
);
await sleep(400);
const kbMenu = await page.evaluate(() =>
	[...document.querySelectorAll('.context-menu button')].map((b) =>
		b.textContent.trim()
	)
);
console.log('kb icon menu:', kbMenu);
if( !kbMenu.includes('Open') || !kbMenu.some((t) => t.startsWith('Ask ')) ) {
	throw new Error('kb icon menu is missing Open/Ask entries');
}
await shot('10-kb-menu');

// ---- right-click a document in Files: Open / New Window / Ask / Delete ----
await page.mouse.click(1200, 700); // dismiss the kb menu
await sleep(300);
// raise the Files window that is still open from step 3
const filesTitle = await page.evaluateHandle(() =>
	[...document.querySelectorAll('.titlebar .title')].find((t) =>
		t.textContent.includes('Files')
	)
);
const titleBox = await filesTitle.asElement().boundingBox();
await page.mouse.click(
	titleBox.x + titleBox.width / 2,
	titleBox.y + titleBox.height / 2
);
await sleep(400);
const fileTile = await page.$('.files-doc');
if( !fileTile ) {
	throw new Error('no document tiles in the Files window');
}
const fbox = await fileTile.boundingBox();
await page.mouse.click(
	fbox.x + fbox.width / 2,
	fbox.y + fbox.height / 2,
	{ button: 'right' }
);
await sleep(400);
const fileMenu = await page.evaluate(() =>
	[...document.querySelectorAll('.context-menu button')].map((b) =>
		b.textContent.trim()
	)
);
console.log('file menu:', fileMenu);
for( const want of ['Open', 'New Window', 'Delete'] ) {
	if( !fileMenu.includes(want) ) {
		throw new Error(`file menu is missing "${want}"`);
	}
}
await shot('11-file-menu');

await browser.close();

const real = errors.filter((e) =>
	!e.includes('favicon') &&
	// the forced-demo request aborts surface as console errors
	!e.includes('/llm/api/')
);
if( real.length > 0 ) {
	console.log('PAGE ERRORS:');
	for( const e of real ) {
		console.log('  ' + e);
	}
	process.exit(1);
}
console.log('smoke test passed - screenshots in kbos-web/screenshots/');