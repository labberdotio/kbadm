//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

// Chat-history probe: open the Agent app in KBOS, send two messages
// in the same window, and log the POST bodies to /api/chat/stream so
// we can see whether the chatId is captured and sent back.
//
//   node scripts/chatprobe.mjs

import puppeteer from 'puppeteer-core';

const BASE = process.env.KBOS_URL ?? 'http://127.0.0.1:8080/llm/kbos/';
const CHROME = '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome';

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

const browser = await puppeteer.launch({
	executablePath: CHROME,
	headless: 'new',
	args: ['--no-sandbox', '--window-size=1600,1000'],
	defaultViewport: { width: 1600, height: 1000 },
});

const page = await browser.newPage();
const posts = [];
page.on('request', (r) => {
	if( r.url().includes('/api/chat/stream') && r.method() === 'POST' ) {
		posts.push(r.postData());
		console.log('POST body:', r.postData());
	}
});

await page.goto(BASE, { waitUntil: 'load' });
await sleep(600);
await page.mouse.click(800, 500);
await page.waitForFunction(
	() => document.querySelector('.menubar-pill') !== null,
	{ timeout: 20000 }
);
await sleep(800);

// open the Agent from the dock (5th item: files, notes, editor, vmax, agent)
const dockItems = await page.$$('.dock-item');
const labels = await page.evaluate(
	() => [...document.querySelectorAll('.dock-item')].map((d) => d.title || d.textContent.trim())
);
console.log('dock:', JSON.stringify(labels));
const idx = labels.findIndex((l) => /agent/i.test(l));
if( idx === -1 ) {
	throw new Error('no Agent in the dock: ' + JSON.stringify(labels));
}
const box = await dockItems[idx].boundingBox();
await page.mouse.click(box.x + box.width / 2, box.y + box.height / 2);
await sleep(1000);

const send = async (text) => {
	const input = await page.waitForSelector('.agent textarea', { timeout: 15000 });
	await input.click();
	await input.type(text);
	await page.keyboard.press('Enter');
};

await send('My favorite color is teal. Reply with just OK.');
// wait for the stream to finish
await sleep(30000);
await send('What is my favorite color? One word.');
await sleep(30000);

// Reload the page: the chat id must survive in localStorage and the
// reopened Agent must resume the same conversation.
await page.reload({ waitUntil: 'load' });
await sleep(600);
await page.mouse.click(800, 500);
await page.waitForFunction(
	() => document.querySelector('.menubar-pill') !== null,
	{ timeout: 20000 }
);
await sleep(1500);
const dockItems2 = await page.$$('.dock-item');
const labels2 = await page.evaluate(
	() => [...document.querySelectorAll('.dock-item')].map((d) => d.title || d.textContent.trim())
);
const idx2 = labels2.findIndex((l) => /agent/i.test(l));
if( idx2 === -1 ) {
	throw new Error('no Agent in the dock after reload: ' + JSON.stringify(labels2));
}
const box2 = await dockItems2[idx2].boundingBox();
await page.mouse.click(box2.x + box2.width / 2, box2.y + box2.height / 2);
await sleep(1000);
await send('And after the reload: favorite color? One word.');
await sleep(30000);

console.log('post count:', posts.length);
await browser.close();