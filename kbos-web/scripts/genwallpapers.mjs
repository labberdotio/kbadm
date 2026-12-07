//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

// Generative SVG wallpapers in the spirit of the flat vector
// wallpaper packs: gradient waves, organic blobs, prism rays, soft
// gradient meshes, dusk meadows and retro suns over neon grids.
// Everything is parametric and seeded, so the same --seed always
// yields the same file:
//
//   node scripts/genwallpapers.mjs --style waves --count 4 --seed 7
//   node scripts/genwallpapers.mjs --style dusk --count 6 --seed 7
//   node scripts/genwallpapers.mjs --style synth --count 4 --seed 7
//   node scripts/genwallpapers.mjs --style all --out wallpapers
//
// Drop the output into src/assets/wallpapers/ and add entries to
// WALLPAPERS in src/apps/registry.jsx to offer them on the desktop.

import { mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const W = 1600;
const H = 1000;

// ---- seeded random (mulberry32) ----

const mulberry32 = (seed) => () => {
	seed |= 0;
	seed = (seed + 0x6D2B79F5) | 0;
	let t = Math.imul(seed ^ (seed >>> 15), 1 | seed);
	t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
	return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
};

// ---- palettes ----

// A wallpaper palette: a dark base plus 4-5 accent hues that stay
// harmonious (analogous, complementary or triadic) with a controlled
// saturation and lightness so nothing turns into neon soup.
const makePalette = (rng) => {
	const h0 = rng() * 360;
	const scheme = rng();
	const hue = (o) => (h0 + o + 360) % 360;
	const offsets =
		scheme < 0.5 ? [0, 25, -25, 50] :
		scheme < 0.8 ? [0, 180, 30, 150] :
		[0, 120, 240, 60];
	const sat = 60 + rng() * 25;
	const dark = 8 + rng() * 8;
	return {
		baseTop: `hsl(${hue(offsets[0])} ${sat * 0.8}% ${dark + 8}%)`,
		baseBottom: `hsl(${hue(offsets[3])} ${sat * 0.7}% ${dark}%)`,
		accents: offsets.map((o) => ({
			h: hue(o),
			s: sat + rng() * 20,
			l: 52 + rng() * 23,
		})),
	};
};

const hsl = ({ h, s, l }, a = 1) =>
	a >= 1
		? `hsl(${h.toFixed(0)} ${s.toFixed(0)}% ${l.toFixed(0)}%)`
		: `hsl(${h.toFixed(0)} ${s.toFixed(0)}% ${l.toFixed(0)}% / ${a.toFixed(2)})`;

const pick = (rng, list) => list[Math.floor(rng() * list.length)];

// ---- shared bits ----

const grain = (opacity = 0.05) => `
	<filter id='grain' x='0' y='0' width='100%' height='100%'>
		<feTurbulence type='fractalNoise' baseFrequency='0.8' numOctaves='2' stitchTiles='stitch' result='n'/>
		<feColorMatrix in='n' type='matrix' values='0 0 0 0 1  0 0 0 0 1  0 0 0 0 1  0 0 0 ${opacity} 0'/>
	</filter>
	<rect width='${W}' height='${H}' filter='url(#grain)'/>`;

// A soft dark vignette that pulls the eye to the middle of the frame.
const vignette = () => `
	<radialGradient id='vig' cx='0.5' cy='0.45' r='0.85'>
		<stop offset='0.55' stop-color='#000' stop-opacity='0'/>
		<stop offset='1' stop-color='#000' stop-opacity='0.45'/>
	</radialGradient>
	<rect width='${W}' height='${H}' fill='url(#vig)'/>`;

// One big soft glow — the focal "wow" light every composition gets.
const glow = (id, x, y, r, color, opacity) => `
	<radialGradient id='${id}' cx='0.5' cy='0.5' r='0.5'>
		<stop offset='0' stop-color='${color}' stop-opacity='${opacity}'/>
		<stop offset='1' stop-color='${color}' stop-opacity='0'/>
	</radialGradient>
	<ellipse cx='${x.toFixed(0)}' cy='${y.toFixed(0)}' rx='${r.toFixed(0)}'
		ry='${(r * 0.72).toFixed(0)}' fill='url(#${id})'/>`;

const svgDoc = (defs, body) =>
	`<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 ${W} ${H}' preserveAspectRatio='xMidYMid slice'>
	<defs>
${defs}
	</defs>
${body}
</svg>
`;

// ---- style: waves (stacked gradient bands) ----

const wavePath = (rng, baseY, amp) => {
	// a smooth curve across the frame from random control points
	const segs = 4 + Math.floor(rng() * 3);
	const pts = [];
	for( let i = 0; i <= segs; i++ ) {
		pts.push({
			x: (i / segs) * (W + 200) - 100,
			y: baseY + (rng() - 0.5) * 2 * amp,
		});
	}
	let d = `M${pts[0].x.toFixed(0)},${pts[0].y.toFixed(0)}`;
	for( let i = 1; i < pts.length; i++ ) {
		const p = pts[i - 1];
		const c = pts[i];
		const mx = ((p.x + c.x) / 2).toFixed(0);
		d += ` C${mx},${p.y.toFixed(0)} ${mx},${c.y.toFixed(0)} ${c.x.toFixed(0)},${c.y.toFixed(0)}`;
	}
	return { d, lastY: pts[pts.length - 1].y };
};

const genWaves = (rng) => {
	const p = makePalette(rng);
	const focus = pick(rng, p.accents);
	const fx = W * (0.25 + rng() * 0.5);
	const fy = H * (0.2 + rng() * 0.3);
	const defs = [`
		<linearGradient id='bg' x1='0' y1='0' x2='0' y2='1'>
			<stop offset='0' stop-color='${p.baseTop}'/>
			<stop offset='1' stop-color='${p.baseBottom}'/>
		</linearGradient>`];
	let body = `\n\t<rect width='${W}' height='${H}' fill='url(#bg)'/>`;
	body += glow('fg', fx, fy, 520, hsl({ ...focus, l: focus.l + 12 }), 0.5);

	const bands = 5 + Math.floor(rng() * 4);
	for( let i = 0; i < bands; i++ ) {
		const a = pick(rng, p.accents);
		const b = pick(rng, p.accents);
		const y = H * (0.15 + 0.75 * (i / bands)) + (rng() - 0.5) * 60;
		const { d } = wavePath(rng, y, 40 + rng() * 90);
		defs.push(`
		<linearGradient id='w${i}' x1='0' y1='0' x2='1' y2='0'>
			<stop offset='0' stop-color='${hsl(a, 0.1)}'/>
			<stop offset='0.5' stop-color='${hsl(a, 0.9)}'/>
			<stop offset='1' stop-color='${hsl(b, 0.3)}'/>
		</linearGradient>`);
		body += `
	<path d='${d} L${W + 100},${H + 50} L-100,${H + 50} Z'
		fill='url(#w${i})' opacity='${(0.3 + rng() * 0.45).toFixed(2)}'/>`;
	}

	body += vignette();
	return svgDoc(defs.join('') + grain(), body);
};

// ---- style: horizon (sun, haze, mountain ridges) ----

// An open Catmull-Rom -> cubic Bezier spline through the given points.
const smoothOpen = (pts) => {
	const f = (n) => n.toFixed(1);
	let d = `M${f(pts[0].x)},${f(pts[0].y)}`;
	for( let i = 0; i < pts.length - 1; i++ ) {
		const p0 = pts[Math.max(0, i - 1)];
		const p1 = pts[i];
		const p2 = pts[i + 1];
		const p3 = pts[Math.min(pts.length - 1, i + 2)];
		const c1x = p1.x + (p2.x - p0.x) / 6;
		const c1y = p1.y + (p2.y - p0.y) / 6;
		const c2x = p2.x - (p3.x - p1.x) / 6;
		const c2y = p2.y - (p3.y - p1.y) / 6;
		d += ` C${f(c1x)},${f(c1y)} ${f(c2x)},${f(c2y)} ${f(p2.x)},${f(p2.y)}`;
	}
	return d;
};

// One mountain ridge: a smooth, flowing skyline in the style of layered
// aerial-perspective illustrations. The silhouette is a sum of a few
// low-frequency waves plus a dominant diagonal tilt (so the range rises
// and falls across the frame instead of sitting flat); a higher-frequency,
// small-amplitude harmonic adds the little sub-peaks and saddles that
// read as distant rocky detail. Sampled finely and smoothed with a
// Catmull-Rom spline — no straight-sided triangles.
const ridgePath = (rng, baseY, amp, tilt) => {
	const nWaves = 2 + Math.floor(rng() * 2);
	const waves = [];
	for( let i = 0; i < nWaves; i++ ) {
		waves.push({
			freq: (0.6 + rng() * 1.2) * (i + 1),
			amp: amp * (0.55 / (i + 1)) * (0.5 + rng()),
			phase: rng() * Math.PI * 2,
		});
	}
	const detail = {
		freq: 3 + rng() * 4,
		amp: amp * (0.08 + rng() * 0.1),
		phase: rng() * Math.PI * 2,
	};
	const crestY = (x) => {
		const u = x / W;
		let yy = baseY + tilt * (0.5 - u);
		for( const wv of waves ) {
			yy -= Math.sin(u * Math.PI * 2 * wv.freq + wv.phase) * wv.amp;
		}
		yy -= Math.sin(u * Math.PI * 2 * detail.freq + detail.phase) * detail.amp;
		return yy;
	};
	const pts = [];
	for( let x = -100; x <= W + 100; x += 55 ) {
		pts.push({ x, y: crestY(x) });
	}
	const d = smoothOpen(pts);
	return { d: d + ` L${W + 100},${H + 50} L-100,${H + 50} Z`, crest: d };
};

const genHorizon = (rng) => {
	const p = makePalette(rng);
	const sun = pick(rng, p.accents);
	const warm = { ...sun, h: sun.h + (rng() < 0.5 ? 20 : -20), l: Math.min(78, sun.l + 22) };
	const cx = W * (0.3 + rng() * 0.4);
	const horizonY = H * (0.42 + rng() * 0.12);
	const sunR = 130 + rng() * 90;
	const cy = horizonY - sunR * (0.15 + rng() * 0.45);
	const slats = rng() < 0.6;

	const defs = [`
		<linearGradient id='bg' x1='0' y1='0' x2='0' y2='1'>
			<stop offset='0' stop-color='${p.baseTop}'/>
			<stop offset='0.55' stop-color='${hsl({ ...pick(rng, p.accents), l: 22 })}'/>
			<stop offset='1' stop-color='${p.baseBottom}'/>
		</linearGradient>
		<linearGradient id='sun' x1='0' y1='0' x2='0' y2='1'>
			<stop offset='0' stop-color='${hsl(warm)}'/>
			<stop offset='0.6' stop-color='${hsl(sun)}'/>
			<stop offset='1' stop-color='${hsl({ ...sun, l: Math.max(30, sun.l - 18) })}'/>
		</linearGradient>
		<filter id='soft40'><feGaussianBlur stdDeviation='40'/></filter>`];

	if( slats ) {
		// the sun's horizontal slats, widening towards the horizon
		let rects = `<rect x='${(cx - sunR - 40).toFixed(0)}' y='${(cy - sunR - 40).toFixed(0)}' width='${(sunR * 2 + 80).toFixed(0)}' height='${(sunR * 2 + 80).toFixed(0)}' fill='#fff'/>`;
		let y = cy + sunR * 0.15;
		let gap = Math.max(6, sunR * 0.05);
		while( y < cy + sunR + 20 ) {
			rects += `<rect x='${(cx - sunR - 40).toFixed(0)}' y='${y.toFixed(0)}' width='${(sunR * 2 + 80).toFixed(0)}' height='${gap.toFixed(0)}' fill='#000'/>`;
			y += gap * 2.6;
			gap *= 1.35;
		}
		defs.push(`<mask id='slats'>${rects}</mask>`);
	}

	let body = `\n\t<rect width='${W}' height='${H}' fill='url(#bg)'/>`;

	// stars in the upper sky
	if( rng() < 0.8 ) {
		body += '\n\t<g fill="#fff">';
		const stars = 10 + Math.floor(rng() * 12);
		for( let i = 0; i < stars; i++ ) {
			body += `<circle cx='${(rng() * W).toFixed(0)}' cy='${(rng() * horizonY * 0.8).toFixed(0)}' r='${(0.8 + rng() * 1).toFixed(1)}' opacity='${(0.3 + rng() * 0.5).toFixed(2)}'/>`;
		}
		body += '</g>';
	}

	// the sun: a big soft glow, the disc (maybe slatted), horizon light
	body += glow('sg', cx, cy, sunR * 2.6, hsl(sun), 0.55);
	body += `
	<circle cx='${cx.toFixed(0)}' cy='${cy.toFixed(0)}' r='${sunR.toFixed(0)}'
		fill='url(#sun)'${slats ? " mask='url(#slats)'" : ''}/>`;
	body += `
	<rect x='0' y='${(horizonY - 14).toFixed(0)}' width='${W}' height='30'
		fill='${hsl(warm, 0.4)}' filter='url(#soft40)'/>`;

	// haze where sky meets land
	body += `
	<ellipse cx='${(W * 0.5).toFixed(0)}' cy='${horizonY.toFixed(0)}' rx='${(W * 0.65).toFixed(0)}'
		ry='${(H * 0.14).toFixed(0)}' fill='${hsl({ ...pick(rng, p.accents), l: 55 })}'
		opacity='0.3' filter='url(#soft40)'/>`;

	// mountain ridges, back to front: 3-5 layered silhouettes with
	// aerial perspective — far ranges lighter and hazier, near ranges
	// almost black. Each ridge flows across the whole frame with its
	// own tilt, so the layers step diagonally instead of stacking peaks.
	const ridges = 3 + Math.floor(rng() * 3);
	for( let i = 0; i < ridges; i++ ) {
		const t = i / Math.max(1, ridges - 1);
		const y = horizonY + 15 + t * (H - horizonY) * 0.55 + (rng() - 0.5) * 24;
		const amp = 45 + t * 80 + rng() * 45;
		const tilt = (rng() - 0.5) * 2 * amp * (0.8 + rng() * 1.0);
		const c = pick(rng, p.accents);
		const fill = `hsl(${(c.h + i * 7).toFixed(0)} ${(c.s * (0.55 - t * 0.3)).toFixed(0)}% ${(44 - t * 34).toFixed(0)}%)`;
		const { d } = ridgePath(rng, y, amp, tilt);
		body += `
	<path d='${d}' fill='${fill}'/>`;
		// a thin haze band just above each far crest pushes it back
		if( i < ridges - 1 ) {
			body += `
	<rect x='0' y='${(y - 90).toFixed(0)}' width='${W}' height='90'
		fill='${p.baseTop}' opacity='${(0.25 * (1 - t)).toFixed(2)}' filter='url(#soft40)'/>`;
		}
	}

	body += vignette();
	return svgDoc(defs.join('') + grain(), body);
};

// ---- style: blobs (organic closed curves) ----

// A closed organic path through N random radii around a centre,
// smoothed with Catmull-Rom -> cubic Bezier conversion.
const blobPath = (rng, cx, cy, r) => {
	const n = 6 + Math.floor(rng() * 4);
	const irr = 0.25 + rng() * 0.35;
	const pts = [];
	for( let i = 0; i < n; i++ ) {
		const ang = (i / n) * Math.PI * 2 + (rng() - 0.5) * 0.3;
		const rad = r * (1 - irr / 2 + rng() * irr);
		pts.push({ x: cx + Math.cos(ang) * rad, y: cy + Math.sin(ang) * rad });
	}
	let d = `M${pts[0].x.toFixed(0)},${pts[0].y.toFixed(0)}`;
	for( let i = 0; i < n; i++ ) {
		const p0 = pts[(i - 1 + n) % n];
		const p1 = pts[i];
		const p2 = pts[(i + 1) % n];
		const p3 = pts[(i + 2) % n];
		const c1x = p1.x + (p2.x - p0.x) / 6;
		const c1y = p1.y + (p2.y - p0.y) / 6;
		const c2x = p2.x - (p3.x - p1.x) / 6;
		const c2y = p2.y - (p3.y - p1.y) / 6;
		d += ` C${c1x.toFixed(0)},${c1y.toFixed(0)} ${c2x.toFixed(0)},${c2y.toFixed(0)} ${p2.x.toFixed(0)},${p2.y.toFixed(0)}`;
	}
	return d + ' Z';
};

const genBlobs = (rng) => {
	const p = makePalette(rng);
	const defs = [`
		<linearGradient id='bg' x1='0' y1='0' x2='1' y2='1'>
			<stop offset='0' stop-color='${p.baseTop}'/>
			<stop offset='1' stop-color='${p.baseBottom}'/>
		</linearGradient>`];
	let body = `\n\t<rect width='${W}' height='${H}' fill='url(#bg)'/>`;

	const count = 4 + Math.floor(rng() * 4);
	for( let i = 0; i < count; i++ ) {
		const a = pick(rng, p.accents);
		const b = pick(rng, p.accents);
		const cx = rng() * W;
		const cy = rng() * H;
		const r = 120 + rng() * 300;
		defs.push(`
		<radialGradient id='b${i}' cx='0.35' cy='0.3' r='0.95'>
			<stop offset='0' stop-color='${hsl({ ...a, l: a.l + 20 })}'/>
			<stop offset='0.6' stop-color='${hsl(a, 0.8)}'/>
			<stop offset='1' stop-color='${hsl(b, 0.1)}'/>
		</radialGradient>`);
		body += `
	<path d='${blobPath(rng, cx, cy, r)}' fill='url(#b${i})'
		opacity='${(0.35 + rng() * 0.45).toFixed(2)}'/>`;
	}

	// a focal glow behind everything, then a vignette for depth
	const focus = pick(rng, p.accents);
	const bodyWithGlow =
		glow('fg', W * (0.25 + rng() * 0.5), H * (0.25 + rng() * 0.4), 560,
			hsl({ ...focus, l: focus.l + 14 }), 0.45) + body;
	return svgDoc(defs.join('') + grain(), bodyWithGlow + vignette());
};

// ---- style: rays (prism wedges from a point) ----

const genRays = (rng) => {
	const p = makePalette(rng);
	const cx = W * (0.3 + rng() * 0.4);
	const cy = H * (0.3 + rng() * 0.4);
	const defs = [`
		<linearGradient id='bg' x1='0' y1='0' x2='1' y2='1'>
			<stop offset='0' stop-color='${p.baseTop}'/>
			<stop offset='1' stop-color='${p.baseBottom}'/>
		</linearGradient>`];
	let body = `\n\t<rect width='${W}' height='${H}' fill='url(#bg)'/>`;

	const rays = 10 + Math.floor(rng() * 8);
	for( let i = 0; i < rays; i++ ) {
		const a0 = (i / rays) * Math.PI * 2 + (rng() - 0.5) * 0.12;
		const a1 = a0 + (0.4 + rng() * 1.2) * (Math.PI * 2 / rays);
		const R = Math.hypot(W, H) * 1.2;
		const x0 = cx + Math.cos(a0) * R;
		const y0 = cy + Math.sin(a0) * R;
		const x1 = cx + Math.cos(a1) * R;
		const y1 = cy + Math.sin(a1) * R;
		const c = pick(rng, p.accents);
		body += `
	<path d='M${cx.toFixed(0)},${cy.toFixed(0)} L${x0.toFixed(0)},${y0.toFixed(0)} L${x1.toFixed(0)},${y1.toFixed(0)} Z'
		fill='${hsl(c, 0.15 + rng() * 0.4)}'/>`;
	}

	// hot core at the origin of the rays, then a vignette
	const focus = pick(rng, p.accents);
	const core = glow(
		'cg', cx, cy, 420, hsl({ ...focus, l: Math.min(82, focus.l + 22) }), 0.7
	);
	return svgDoc(defs.join('') + grain(),
		core + body + vignette());
};

// ---- style: mesh (soft blurred gradient fields) ----

const genMesh = (rng) => {
	const p = makePalette(rng);
	const defs = [`
		<linearGradient id='bg' x1='0' y1='0' x2='1' y2='1'>
			<stop offset='0' stop-color='${p.baseTop}'/>
			<stop offset='1' stop-color='${p.baseBottom}'/>
		</linearGradient>
		<filter id='soft' x='-60%' y='-60%' width='220%' height='220%'>
			<feGaussianBlur stdDeviation='110'/>
		</filter>`];
	let body = `\n\t<rect width='${W}' height='${H}' fill='url(#bg)'/>`;

	const fields = 5 + Math.floor(rng() * 4);
	for( let i = 0; i < fields; i++ ) {
		const c = pick(rng, p.accents);
		defs.push(`
		<radialGradient id='m${i}' cx='0.5' cy='0.5' r='0.5'>
			<stop offset='0' stop-color='${hsl({ ...c, l: c.l + 15 }, 0.9)}'/>
			<stop offset='1' stop-color='${hsl(c, 0)}'/>
		</radialGradient>`);
		body += `
	<ellipse cx='${(rng() * W).toFixed(0)}' cy='${(rng() * H).toFixed(0)}'
		rx='${(250 + rng() * 400).toFixed(0)}' ry='${(180 + rng() * 300).toFixed(0)}'
		fill='url(#m${i})' filter='url(#soft)' opacity='${(0.45 + rng() * 0.4).toFixed(2)}'/>`;
	}

	return svgDoc(defs.join('') + grain(0.04), body + vignette());
};

// ---- style: dusk (sunset meadow with silhouetted grass) ----

// The reference scene: a cool grey-to-peach sky, soft warm and teal
// cloud ribbons, layered blue ridges and a near-black foreground bank
// covered in grass. The palette stays close to that dusk range while
// the seed shifts the light, the slope and the clumps.
const duskPalette = (rng) => {
	const warmH = 22 + rng() * 12;
	const coolH = 190 + rng() * 14;
	return {
		skyTop: { h: coolH, s: 7 + rng() * 6, l: 56 + rng() * 7 },
		skyMid: { h: coolH - 4, s: 9 + rng() * 5, l: 48 + rng() * 6 },
		peach: { h: warmH, s: 52 + rng() * 14, l: 68 + rng() * 5 },
		cream: { h: warmH + 5, s: 88, l: 91 },
		slate: { h: coolH, s: 9, l: 42 },
		teal: { h: coolH + 4, s: 30 + rng() * 8, l: 34 + rng() * 4 },
		deep: { h: coolH + 5, s: 55, l: 20 },
		ink: { h: coolH + 7, s: 78, l: 8 },
	};
};

const clamp01 = (v) => Math.max(0, Math.min(1, v));

// A closed Catmull-Rom spline through the points, used for clouds.
const smoothClosed = (pts) => {
	const f = (n) => n.toFixed(1);
	let d = `M${f(pts[0].x)},${f(pts[0].y)}`;
	for( let i = 0; i < pts.length; i++ ) {
		const p0 = pts[(i - 1 + pts.length) % pts.length];
		const p1 = pts[i];
		const p2 = pts[(i + 1) % pts.length];
		const p3 = pts[(i + 2) % pts.length];
		const c1x = p1.x + (p2.x - p0.x) / 6;
		const c1y = p1.y + (p2.y - p0.y) / 6;
		const c2x = p2.x - (p3.x - p1.x) / 6;
		const c2y = p2.y - (p3.y - p1.y) / 6;
		d += ` C${f(c1x)},${f(c1y)} ${f(c2x)},${f(c2y)} ${f(p2.x)},${f(p2.y)}`;
	}
	return d + ' Z';
};

// A long, feathered cloud ribbon: tapered ends, a wobbling spine and
// a soft tilt so the banks drift across the sky instead of sitting
// flat on the horizon.
const wispPath = (rng, cx, cy, len, thick, tilt) => {
	const n = 9 + Math.floor(rng() * 5);
	const phase = rng() * Math.PI * 2;
	const top = [];
	const bottom = [];
	for( let i = 0; i < n; i++ ) {
		const u = i / (n - 1);
		const env = Math.pow(Math.sin(Math.PI * u), 0.7);
		const x = cx - len / 2 + u * len;
		const y = cy + tilt * (u - 0.5) + Math.sin(u * Math.PI * 2 + phase) * thick * 0.35;
		top.push({ x, y: y - thick * env * (0.35 + rng() * 0.5) });
		bottom.push({ x, y: y + thick * env * (0.25 + rng() * 0.45) });
	}
	return smoothClosed(top.concat(bottom.reverse()));
};

// A broad cloud mass: an irregular closed blob with a soft vertical
// gradient, used for the big teal bank in the upper left and the
// cream bloom in the upper right of the reference sky.
const cloudMass = (rng, cx, cy, rx, ry, wobble = 0.3) => {
	const n = 9 + Math.floor(rng() * 5);
	const pts = [];
	for( let i = 0; i < n; i++ ) {
		const a = (i / n) * Math.PI * 2;
		const k = 1 + (rng() - 0.5) * wobble;
		pts.push({ x: cx + Math.cos(a) * rx * k, y: cy + Math.sin(a) * ry * k });
	}
	return smoothClosed(pts);
};

// The near bank: a broad, smooth slope that enters high on one side
// and settles towards the other, leaving the sky open on the far side.
const duskCrest = (rng) => {
	const flip = rng() < 0.45;
	const high = H * (0.14 + rng() * 0.15);
	const low = H * (0.58 + rng() * 0.14);
	const phase = rng() * Math.PI * 2;
	const amp = H * (0.015 + rng() * 0.035);
	return (x) => {
		const u = clamp01((flip ? W - x : x) / W);
		const base = high + (low - high) * Math.pow(u, 0.82);
		return base
			+ Math.sin(u * Math.PI * 2 + phase) * amp
			+ Math.sin(u * Math.PI * 5.3 + phase * 0.7) * amp * 0.35;
	};
};

// One tapered grass blade: a filled curve from a wide base to a fine
// tip, bowed by `lean` and a little sideways bend.
const bladePath = (rng, x, y, h, lean, width) => {
	const f = (n) => n.toFixed(1);
	const tipX = x + lean * h;
	const tipY = y - h;
	const midX = x + lean * h * 0.45;
	const midY = y - h * 0.55;
	const bend = width * (0.8 + rng() * 1.2);
	return `M${f(x - width)},${f(y)}`
		+ ` C${f(x - width * 0.2 - bend)},${f(y - h * 0.4)} ${f(midX - width * 0.4)},${f(midY)} ${f(tipX)},${f(tipY)}`
		+ ` C${f(midX + width * 0.15)},${f(midY)} ${f(x + width * 0.4 + bend)},${f(y - h * 0.45)} ${f(x + width)},${f(y)}`
		+ ` Q${f(x)},${f(y + width * 1.4)} ${f(x - width)},${f(y)} Z`;
};

const grassTuft = (rng, x, y, h, fill) => {
	const blades = 6 + Math.floor(rng() * 9);
	let d = '';
	for( let i = 0; i < blades; i++ ) {
		const bh = h * (0.35 + rng() * 0.75);
		const lean = (rng() - 0.5) * 0.85;
		const bx = x + (rng() - 0.5) * h * 0.5;
		const by = y + (rng() - 0.5) * h * 0.1;
		const w = Math.max(1.1, h * (0.009 + rng() * 0.015));
		d += bladePath(rng, bx, by, bh, lean, w);
	}
	return `\n\t<path d='${d}' fill='${fill}'/>`;
};

const genDusk = (rng) => {
	const p = duskPalette(rng);
	const f = (n) => n.toFixed(1);

	const defs = [`
		<linearGradient id='sky' x1='0' y1='0' x2='0' y2='1'>
			<stop offset='0' stop-color='${hsl(p.skyTop)}'/>
			<stop offset='0.45' stop-color='${hsl(p.skyMid)}'/>
			<stop offset='0.76' stop-color='${hsl(p.peach)}'/>
			<stop offset='1' stop-color='${hsl({ ...p.peach, l: p.peach.l - 8 })}'/>
		</linearGradient>
		<filter id='soft12'><feGaussianBlur stdDeviation='12'/></filter>
		<filter id='soft40'><feGaussianBlur stdDeviation='40'/></filter>`];

	let body = `\n\t<rect width='${W}' height='${H}' fill='url(#sky)'/>`;

	// The warm light that makes the dusk: a high cream bloom and a
	// wider peach wash nearer the horizon.
	body += glow('duskglow', W * (0.5 + (rng() - 0.5) * 0.5), H * (0.1 + rng() * 0.24),
		420 + rng() * 260, hsl(p.cream), 0.6);
	body += glow('duskpeach', W * (0.35 + rng() * 0.5), H * (0.35 + rng() * 0.18),
		480 + rng() * 220, hsl(p.peach), 0.35);

	// The two-temperature sky of the reference: a big, dark teal mass
	// anchored in the upper left and a cream bloom in the upper right.
	// These sit above the bloom so the left corner stays heavy while
	// the right stays luminous.
	const masses = [
		{
			cx: W * (0.02 + rng() * 0.28), cy: H * (-0.06 + rng() * 0.12),
			rx: W * (0.26 + rng() * 0.22), ry: H * (0.16 + rng() * 0.16),
			top: { ...p.teal, l: p.teal.l + 9 }, bottom: { ...p.deep, l: p.deep.l - 3 },
			op: 0.9,
		},
		{
			cx: W * (0.02 + rng() * 0.22), cy: H * (0.17 + rng() * 0.13),
			rx: W * (0.18 + rng() * 0.2), ry: H * (0.1 + rng() * 0.1),
			top: { ...p.teal, l: p.teal.l + 5 }, bottom: { ...p.deep },
			op: 0.72,
		},
		{
			cx: W * (0.6 + rng() * 0.3), cy: H * (0.0 + rng() * 0.18),
			rx: W * (0.24 + rng() * 0.2), ry: H * (0.14 + rng() * 0.12),
			top: p.cream, bottom: p.peach, op: 0.9,
		},
	];
	for( let i = 0; i < masses.length; i++ ) {
		const m = masses[i];
		defs.push(`
		<linearGradient id='cm${i}' x1='0' y1='0' x2='0' y2='1'>
			<stop offset='0' stop-color='${hsl(m.top)}'/>
			<stop offset='1' stop-color='${hsl(m.bottom)}'/>
		</linearGradient>`);
		body += `
	<path d='${cloudMass(rng, m.cx, m.cy, m.rx, m.ry)}' fill='url(#cm${i})'
		opacity='${m.op}' filter='url(#soft12)'/>`;
	}

	// Warm cloud banks first, then cooler teal ribbons over them, so
	// the sky keeps the two-temperature layering of the reference.
	const warmClouds = 4 + Math.floor(rng() * 3);
	for( let i = 0; i < warmClouds; i++ ) {
		const len = W * (0.28 + rng() * 0.5);
		const cx = rng() * W;
		const cy = H * (0.04 + rng() * 0.3);
		const thick = 18 + rng() * 48;
		const tilt = (rng() - 0.5) * 90;
		defs.push(`
		<linearGradient id='wc${i}' x1='0' y1='0' x2='1' y2='0'>
			<stop offset='0' stop-color='${hsl(p.peach, 0)}'/>
			<stop offset='0.35' stop-color='${hsl(p.cream, 0.55 + rng() * 0.3)}'/>
			<stop offset='0.7' stop-color='${hsl(p.cream, 0.7)}'/>
			<stop offset='1' stop-color='${hsl(p.peach, 0)}'/>
		</linearGradient>`);
		body += `
	<path d='${wispPath(rng, cx, cy, len, thick, tilt)}' fill='url(#wc${i})'
		opacity='${(0.35 + rng() * 0.4).toFixed(2)}'/>`;
	}

	const tealClouds = 3 + Math.floor(rng() * 3);
	for( let i = 0; i < tealClouds; i++ ) {
		const len = W * (0.45 + rng() * 0.5);
		const cx = rng() * W;
		const cy = H * (0.08 + rng() * 0.35);
		const thick = 25 + rng() * 70;
		const tilt = (rng() - 0.5) * 110;
		defs.push(`
		<linearGradient id='tc${i}' x1='0' y1='0' x2='1' y2='0'>
			<stop offset='0' stop-color='${hsl(p.teal, 0)}'/>
			<stop offset='0.3' stop-color='${hsl(p.teal, 0.55)}'/>
			<stop offset='0.65' stop-color='${hsl(p.slate, 0.7)}'/>
			<stop offset='1' stop-color='${hsl(p.slate, 0)}'/>
		</linearGradient>`);
		body += `
	<path d='${wispPath(rng, cx, cy, len, thick, tilt)}' fill='url(#tc${i})'
		opacity='${(0.35 + rng() * 0.35).toFixed(2)}'/>`;
	}

	// Layered ridges with aerial perspective: far ranges stay light
	// and hazy, near ranges sink towards the ink of the foreground.
	const horizonY = H * (0.4 + rng() * 0.1);
	const ridges = 3 + Math.floor(rng() * 3);
	for( let i = 0; i < ridges; i++ ) {
		const t = ridges > 1 ? i / (ridges - 1) : 1;
		const y = horizonY + t * (H - horizonY) * 0.48 + (rng() - 0.5) * 24;
		const amp = 40 + t * 85 + rng() * 40;
		const tilt = (rng() - 0.5) * 2 * amp * (0.8 + rng());
		const base = {
			h: p.teal.h + (rng() - 0.5) * 8,
			s: p.teal.s * (1 - t * 0.3),
			l: 36 - t * 18,
		};
		defs.push(`
		<linearGradient id='r${i}' x1='0' y1='0' x2='0' y2='1'>
			<stop offset='0' stop-color='${hsl({ ...base, l: base.l + 7 })}'/>
			<stop offset='1' stop-color='${hsl({ ...base, l: base.l - 6 })}'/>
		</linearGradient>`);
		const { d } = ridgePath(rng, y, amp, tilt);
		body += `
	<path d='${d}' fill='url(#r${i})'/>`;
		if( i < ridges - 1 ) {
			body += `
	<rect x='0' y='${f(y - 90)}' width='${W}' height='90'
		fill='${hsl({ ...p.skyMid, l: p.skyMid.l + 4 })}'
		opacity='${(0.22 * (1 - t)).toFixed(2)}' filter='url(#soft40)'/>`;
		}
	}

	// The near bank and its grass silhouette.
	const crest = duskCrest(rng);
	const points = [];
	for( let x = -140; x <= W + 140; x += 35 ) {
		points.push({ x, y: crest(x) });
	}
	const crestD = smoothOpen(points);

	defs.push(`
		<linearGradient id='bank' x1='0' y1='0' x2='0' y2='1'>
			<stop offset='0' stop-color='${hsl({ ...p.deep, l: p.deep.l + 4 })}'/>
			<stop offset='0.45' stop-color='${hsl({ ...p.ink, l: p.ink.l + 5 })}'/>
			<stop offset='1' stop-color='${hsl(p.ink)}'/>
		</linearGradient>
		<linearGradient id='grassFar' x1='0' y1='0' x2='0' y2='1'>
			<stop offset='0' stop-color='${hsl({ ...p.ink, l: p.ink.l + 5 })}'/>
			<stop offset='1' stop-color='${hsl({ ...p.ink, l: p.ink.l + 1 })}'/>
		</linearGradient>
		<linearGradient id='grassNear' x1='0' y1='0' x2='0' y2='1'>
			<stop offset='0' stop-color='${hsl({ ...p.ink, l: p.ink.l + 2 })}'/>
			<stop offset='1' stop-color='${hsl({ ...p.ink, l: Math.max(2, p.ink.l - 3) })}'/>
		</linearGradient>`);

	body += `
	<path d='${crestD} L${W + 140},${H + 120} L-140,${H + 120} Z' fill='url(#bank)'/>`;
	body += `
	<path d='${crestD}' fill='none' stroke='${hsl(p.cream, 0.55)}'
		stroke-width='2' opacity='0.18' filter='url(#soft12)'/>`;

	const tufts = 26 + Math.floor(rng() * 16);
	for( let i = 0; i < tufts; i++ ) {
		const x = -80 + rng() * (W + 160);
		const top = crest(x);
		const depth = Math.pow(rng(), 0.75);
		const y = Math.min(H + 80, top + 8 + depth * (H - top + 40));
		const h = (18 + depth * 150) * (0.75 + rng() * 0.6);
		body += grassTuft(rng, x, y, h, depth > 0.55 ? 'url(#grassNear)' : 'url(#grassFar)');
	}

	body += vignette();
	return svgDoc(defs.join('') + grain(), body);
};

// ---- style: synth (retro striped sun over a perspective grid) ----
//
// The reference scene: a near-black teal sky fading to indigo, a large
// pink-to-violet sun standing on the horizon, low dark hills at the
// edges, a hot magenta horizon line and a glowing purple grid running
// from the vanishing point off the bottom of the frame.

// Faint pinpricks, densest near the zenith and thinning out before the
// horizon haze.
const synthStars = (rng, maxY) => {
	const n = 18 + Math.floor(rng() * 26);
	let body = '\n\t<g fill="#fff">';
	for( let i = 0; i < n; i++ ) {
		const y = Math.pow(rng(), 1.7) * maxY;
		body += `<circle cx='${(rng() * W).toFixed(0)}' cy='${y.toFixed(0)}'
			r='${(0.5 + rng() * 0.9).toFixed(1)}'
			opacity='${(0.1 + rng() * 0.3).toFixed(2)}'/>`;
	}
	return body + '</g>';
};

// The sun's horizontal cut-outs: they begin just below the equator and
// widen as they descend, so the base dissolves into the horizon glow.
const synthSlats = (cx, cy, r, rng) => {
	const x = (cx - r - 2).toFixed(1);
	const w = (r * 2 + 4).toFixed(1);
	let mask = `
		<rect x='${x}' y='${(cy - r - 2).toFixed(1)}' width='${w}' height='${(r * 2 + 4).toFixed(1)}' fill='#fff'/>`;
	let y = cy + r * rng() * 0.06;
	let gap = r * (0.035 + rng() * 0.02);
	while( y < cy + r ) {
		mask += `
		<rect x='${x}' y='${y.toFixed(1)}' width='${w}' height='${gap.toFixed(1)}' fill='#000'/>`;
		y += gap * (2.2 + rng() * 0.6);
		gap *= 1.55 + rng() * 0.3;
	}
	return mask;
};

// Two low, soft hills that rise at the frame edges and sink back to
// the horizon under the sun, leaving the centre open.
const synthHills = (rng, horizonY) => {
	const humps = [
		{ at: 0.04 + rng() * 0.06, width: 0.16 + rng() * 0.06, amp: H * (0.055 + rng() * 0.035) },
		{ at: 0.8 + rng() * 0.06, width: 0.15 + rng() * 0.06, amp: H * (0.045 + rng() * 0.03) },
	];
	const wobble = rng() * Math.PI * 2;
	const crest = (u) => {
		let y = horizonY;
		for( const h of humps ) {
			y -= h.amp * Math.exp(-Math.pow((u - h.at) / h.width, 2));
		}
		y -= Math.sin(u * Math.PI * 2 * 1.4 + wobble) * H * 0.003;
		return y;
	};
	const pts = [];
	for( let x = -80; x <= W + 80; x += 30 ) {
		pts.push({ x, y: crest(x / W) });
	}
	return smoothOpen(pts);
};

// The neon floor: rays fanning out of a vanishing point just under the
// horizon plus rungs that tighten towards it. Both are drawn twice, a
// blurred glow under a crisp line, and faded in with a mask so nothing
// crosses the hills.
const synthGrid = (rng, vpx, vpy, color) => {
	const bottom = H + 40;
	const step = W * (0.4 + rng() * 0.03);
	let rays = '';
	for( let k = -8; k <= 8; k++ ) {
		rays += `<path d='M${vpx.toFixed(0)},${vpy.toFixed(0)} L${(vpx + k * step).toFixed(0)},${bottom}'/>`;
	}
	const lines = 5 + Math.floor(rng() * 3);
	let rungs = '';
	for( let i = 1; i <= lines; i++ ) {
		const y = vpy + (bottom - vpy) * Math.pow(i / lines, 1.55);
		rungs += `<path d='M-40,${y.toFixed(1)} L${W + 40},${y.toFixed(1)}'/>`;
	}
	const stroke = `stroke='${color}' fill='none' stroke-linecap='round'`;
	return `
	<g mask='url(#floorfade)'>
		<g ${stroke} stroke-width='7' opacity='0.45' filter='url(#gridblur)'>${rays}${rungs}</g>
		<g ${stroke} stroke-width='1.9' opacity='0.95'>${rays}${rungs}</g>
	</g>`;
};

const genSynth = (rng) => {
	const horizonY = H * (0.515 + rng() * 0.015);
	const vpx = W * 0.5;
	const vpy = horizonY + H * 0.012;
	const sunR = H * (0.165 + rng() * 0.022);
	const cx = W * 0.5 + (rng() - 0.5) * W * 0.02;
	const cy = horizonY - sunR * 0.98;

	const hZenith = 228 + rng() * 10;
	const hPink = 318 + rng() * 10;
	const hSun = 280 + rng() * 8;
	const hGlow = 290 + rng() * 10;
	const hHill = 168 + rng() * 14;
	const glowCol = hsl({ h: hGlow, s: 78, l: 60 });

	const defs = [`
		<linearGradient id='ssky' x1='0' y1='0' x2='0' y2='1'>
			<stop offset='0' stop-color='${hsl({ h: hZenith - 42, s: 20, l: 4 })}'/>
			<stop offset='0.3' stop-color='${hsl({ h: hZenith - 4, s: 32, l: 13 })}'/>
			<stop offset='0.68' stop-color='${hsl({ h: hZenith, s: 40, l: 22 })}'/>
			<stop offset='0.9' stop-color='${hsl({ h: hZenith, s: 42, l: 28 })}'/>
			<stop offset='1' stop-color='${hsl({ h: hZenith, s: 42, l: 31 })}'/>
		</linearGradient>
		<linearGradient id='ssun' x1='0' y1='0' x2='0' y2='1'>
			<stop offset='0' stop-color='${hsl({ h: hPink, s: 52, l: 66 })}'/>
			<stop offset='0.4' stop-color='${hsl({ h: hPink - 12, s: 50, l: 60 })}'/>
			<stop offset='0.78' stop-color='${hsl({ h: hSun, s: 58, l: 59 })}'/>
			<stop offset='1' stop-color='${hsl({ h: hGlow, s: 70, l: 60 })}'/>
		</linearGradient>
		<radialGradient id='sglow' cx='0.5' cy='0.5' r='0.5'>
			<stop offset='0' stop-color='${glowCol}' stop-opacity='0.5'/>
			<stop offset='0.45' stop-color='${glowCol}' stop-opacity='0.16'/>
			<stop offset='1' stop-color='${glowCol}' stop-opacity='0'/>
		</radialGradient>
		<linearGradient id='sfloor' x1='0' y1='0' x2='0' y2='1'>
			<stop offset='0' stop-color='${hsl({ h: hSun, s: 30, l: 10 })}'/>
			<stop offset='0.35' stop-color='${hsl({ h: 232, s: 30, l: 8 })}'/>
			<stop offset='1' stop-color='${hsl({ h: 225, s: 32, l: 6 })}'/>
		</linearGradient>
		<linearGradient id='shaze' x1='0' y1='0' x2='0' y2='1'>
			<stop offset='0' stop-color='${glowCol}' stop-opacity='0'/>
			<stop offset='0.45' stop-color='${glowCol}' stop-opacity='0.5'/>
			<stop offset='1' stop-color='${glowCol}' stop-opacity='0'/>
		</linearGradient>
		<linearGradient id='floorgrad' x1='0' y1='0' x2='0' y2='1'>
			<stop offset='0' stop-color='#000'/>
			<stop offset='0.06' stop-color='#fff' stop-opacity='0.18'/>
			<stop offset='0.22' stop-color='#fff' stop-opacity='0.65'/>
			<stop offset='1' stop-color='#fff'/>
		</linearGradient>
		<mask id='floorfade'>
			<rect x='0' y='${(vpy - 4).toFixed(1)}' width='${W}' height='${(H - vpy + 44).toFixed(1)}' fill='url(#floorgrad)'/>
		</mask>
		<filter id='landblur'><feGaussianBlur stdDeviation='26'/></filter>
		<filter id='gridblur' x='-5%' y='-5%' width='110%' height='110%'>
			<feGaussianBlur stdDeviation='4'/>
		</filter>
		<filter id='horizonblur' x='-5%' y='-400%' width='110%' height='900%'>
			<feGaussianBlur stdDeviation='9'/>
		</filter>
		<mask id='sslatmask'>${synthSlats(cx, cy, sunR, rng)}</mask>`];

	let body = `
	<rect width='${W}' height='${(horizonY + 2).toFixed(0)}' fill='url(#ssky)'/>`;
	body += synthStars(rng, horizonY * 0.72);

	// the sun: a wide halo, then the slatted disc, its base on the horizon
	body += `
	<ellipse cx='${cx.toFixed(0)}' cy='${cy.toFixed(0)}' rx='${(sunR * 2.9).toFixed(0)}'
		ry='${(sunR * 2.4).toFixed(0)}' fill='url(#sglow)'/>
	<circle cx='${cx.toFixed(0)}' cy='${cy.toFixed(0)}' r='${sunR.toFixed(0)}'
		fill='url(#ssun)' mask='url(#sslatmask)'/>`;

	// the horizon: a soft band of light with a hot filament inside it
	body += `
	<rect x='0' y='${(horizonY - 6).toFixed(0)}' width='${W}' height='12'
		fill='${glowCol}' opacity='0.55' filter='url(#horizonblur)'/>
	<rect x='0' y='${(horizonY - 1.1).toFixed(0)}' width='${W}' height='2.2'
		fill='${hsl({ h: hGlow, s: 85, l: 72 })}' opacity='0.6'/>`;

	// the floor: a dark plane, a band of haze at the horizon and a
	// violet pool of reflected light under the sun
	body += `
	<rect x='0' y='${horizonY.toFixed(0)}' width='${W}' height='${(H - horizonY).toFixed(0)}' fill='url(#sfloor)'/>
	<rect x='0' y='${horizonY.toFixed(0)}' width='${W}' height='${(H * 0.13).toFixed(0)}' fill='url(#shaze)'/>
	<ellipse cx='${vpx.toFixed(0)}' cy='${(vpy + H * 0.07).toFixed(0)}'
		rx='${(W * 0.2).toFixed(0)}' ry='${(H * 0.09).toFixed(0)}'
		fill='${glowCol}' opacity='0.22' filter='url(#landblur)'/>`;

	// low hills at the edges, then the grid in front of them
	body += `
	<path d='${synthHills(rng, horizonY)} L${W + 80},${(horizonY + H * 0.022).toFixed(0)} L-80,${(horizonY + H * 0.022).toFixed(0)} Z'
		fill='${hsl({ h: hHill, s: 32, l: 5.5 })}'/>`;
	body += synthGrid(rng, vpx, vpy, hsl({ h: hGlow, s: 75, l: 64 }));

	body += vignette();
	return svgDoc(defs.join('') + grain(0.045), body);
};

const GENERATORS = {
	horizon: genHorizon,
	dusk: genDusk,
	synth: genSynth,
	waves: genWaves,
	blobs: genBlobs,
	rays: genRays,
	mesh: genMesh,
};

// ---- cli ----

const arg = (name, fallback) => {
	const i = process.argv.indexOf(`--${name}`);
	return i >= 0 ? process.argv[i + 1] : fallback;
};

const style = arg('style', 'all');
const count = parseInt(arg('count', '1'), 10);
const seed = parseInt(arg('seed', String(Date.now() % 100000)), 10);
const out = arg('out', 'wallpapers');

mkdirSync(out, { recursive: true });

const styles = style === 'all' ? Object.keys(GENERATORS) : [style];
for( const s of styles ) {
	const gen = GENERATORS[s];
	if( !gen ) {
		throw new Error(`unknown style '${s}' (try: ${Object.keys(GENERATORS).join(', ')}, all)`);
	}
	for( let i = 0; i < count; i++ ) {
		const file = join(out, `${s}-${seed}-${i + 1}.svg`);
		writeFileSync(file, gen(mulberry32(seed * 1000 + i)));
		console.log('wrote', file);
	}
}