//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

// A small, dependency-free markdown renderer for the Notes preview.
// The text is HTML-escaped up front and the markup is built from the
// escaped source, so a document - imported text or otherwise - can
// never inject HTML into the page. The subset covers what the derived
// content actually uses: headings, emphasis, code (inline and fenced),
// lists, quotes, tables, links, rules, and paragraphs whose single
// newlines are kept as line breaks, so hard-wrapped notes read as
// written.

const ESCAPES = {
	'&': '&amp;',
	'<': '&lt;',
	'>': '&gt;',
	'"': '&quot;',
};

function escapeHtml(
	s
) {
	return s.replace(
		/[&<>"]/g,
		(c) => ESCAPES[c]
	);
}

// Inline spans on already-escaped text: code, links, bold, italic.
// Code spans are pulled out first so the emphasis rules cannot chew
// through their contents; underscores are left alone on purpose so
// snake_case words survive untouched.
function inline(
	s
) {
	const codes = [];
	s = s.replace(
		/`([^`]+)`/g,
		(_, code) => {
			codes.push(`<code>${code}</code>`);
			return `\u0000${codes.length - 1}\u0000`;
		}
	);
	s = s.replace(
		/\[([^\]]+)\]\((https?:\/\/[^)\s]+)\)/g,
		(_, label, href) =>
			`<a href="${href}" target="_blank" rel="noopener noreferrer">${label}</a>`
	);
	s = s.replace(
		/\*\*([^*]+)\*\*/g,
		'<strong>$1</strong>'
	);
	s = s.replace(
		/(^|[\s(>])\*([^*\n]+)\*(?=[\s.,;:!?)]|$)/g,
		'$1<em>$2</em>'
	);
	return s.replace(
		/\u0000(\d+)\u0000/g,
		(_, i) => codes[Number(i)]
	);
}

// Does the text carry markdown structure worth rendering? The
// detector is deliberately conservative: imported text fakes
// markdown all the time - shell scripts full of "# zfs create ..."
// lines, PDF extractions where "2022) and ..." reads as an ordered
// list, prose with a stray * - so a fence on its own, or a stack of
// heading/list lines alone, does not earn the rendered view. Real
// markdown - derived notes above all - carries at least one strong
// structural feature plain prose essentially never has: bold, a
// link, a table, or a quote. The toolbar toggle can always force
// either view, so a wrong guess here is one click away from right.
export function looksLikeMarkdown(
	text
) {

	if( !text ) {
		return false;
	}

	let fence = false;
	let hits = 0;
	const kinds = new Set();

	const lines = text.split('\n');
	for( let i = 0; i < lines.length; i++ ) {
		const line = lines[i];
		if( /^\s*```/.test(line) ) {
			fence = true;
			continue;
		}
		if( /^#{1,6}\s+\S/.test(line) ) {
			kinds.add('heading');
			hits++;
		} else if( /^\s*([-*+]|\d{1,2}[.)])\s+\S/.test(line) ) {
			// ordered items cap at two digits so a wrapped line
			// starting with a year is not read as a list
			kinds.add('list');
			hits++;
		} else if( /^\s*>/.test(line) ) {
			kinds.add('quote');
			hits++;
		} else if( /\*\*[^*\n]+\*\*/.test(line) ) {
			kinds.add('bold');
			hits++;
		} else if( /\[[^\]]+\]\(https?:\/\/[^)\s]+\)/.test(line) ) {
			kinds.add('link');
			hits++;
		} else if( (i + 1 < lines.length)
			&& /^\s*\|.*\|\s*$/.test(line)
			&& /^\s*\|?\s*:?-{3,}:?\s*(\|\s*:?-{3,}:?\s*)*\|?\s*$/.test(lines[i + 1]) ) {
			// a table only counts when a pipe row is followed by
			// its ---|--- separator, like the renderer requires;
			// stray pipes in extracted text do not
			kinds.add('table');
			hits++;
			i++;
		}
	}

	if( fence ) {
		return true;
	}
	const strong = kinds.has('bold') || kinds.has('link')
		|| kinds.has('table') || kinds.has('quote');
	return strong && (kinds.size >= 2) && (hits >= 3);

}

/**
 * Render markdown text to HTML. Escape first, format after, so the
 * result is safe to hand to dangerouslySetInnerHTML.
 *
 * @param text the markdown source
 * @return the HTML string
 */
export function renderMarkdown(
	text
) {

	if( !text ) {
		return '';
	}

	const lines = escapeHtml(text).split('\n');
	const out = [];

	let para = [];
	let list = null; // 'ul' | 'ol' while inside a list
	let table = null; // collected table rows

	const flushPara = () => {
		if( para.length > 0 ) {
			out.push(`<p>${inline(para.join('<br>\n'))}</p>`);
			para = [];
		}
	};

	const flushList = () => {
		if( list ) {
			out.push(`</${list}>`);
			list = null;
		}
	};

	const flushTable = () => {
		if( !table ) {
			return;
		}
		const [head, ...body] = table;
		out.push(
			'<table><thead><tr>'
			+ head.map((c) => `<th>${inline(c)}</th>`).join('')
			+ '</tr></thead><tbody>'
			+ body.map(
				(row) => '<tr>'
					+ row.map((c) => `<td>${inline(c)}</td>`).join('')
					+ '</tr>'
			).join('')
			+ '</tbody></table>'
		);
		table = null;
	};

	const tableRow = (line) =>
		line.trim().replace(/^\||\|$/g, '')
			.split('|')
			.map((c) => c.trim());

	const isSeparator = (line) =>
		/^\s*\|?\s*:?-{3,}:?\s*(\|\s*:?-{3,}:?\s*)*\|?\s*$/.test(line);

	for( let i = 0; i < lines.length; i++ ) {
		const line = lines[i];

		// fenced code block: verbatim until the closing fence
		const fence = line.match(/^\s*```\s*(\S*)/);
		if( fence ) {
			flushPara();
			flushList();
			flushTable();
			const code = [];
			i++;
			while( (i < lines.length) && !/^\s*```/.test(lines[i]) ) {
				code.push(lines[i]);
				i++;
			}
			const lang = fence[1] ? ` class="language-${fence[1]}"` : '';
			out.push(`<pre><code${lang}>${code.join('\n')}</code></pre>`);
			continue;
		}

		// a table: a pipe row followed by the ---|--- separator
		if( /^\s*\|.*\|\s*$/.test(line) && (i + 1 < lines.length)
			&& isSeparator(lines[i + 1]) ) {
			flushPara();
			flushList();
			table = [tableRow(line)];
			i += 2;
			while( (i < lines.length) && /^\s*\|.*\|\s*$/.test(lines[i]) ) {
				table.push(tableRow(lines[i]));
				i++;
			}
			i--;
			flushTable();
			continue;
		}

		if( line.trim() === '' ) {
			flushPara();
			flushList();
			continue;
		}

		// headings and rules
		const heading = line.match(/^(#{1,6})\s+(.*)$/);
		if( heading ) {
			flushPara();
			flushList();
			const level = heading[1].length;
			out.push(`<h${level}>${inline(heading[2])}</h${level}>`);
			continue;
		}
		if( /^\s*([-*_])\s*\1\s*\1[\s\-*_]*$/.test(line) ) {
			flushPara();
			flushList();
			out.push('<hr>');
			continue;
		}

		// block quote: one level, consecutive > lines
		const quote = line.match(/^\s*&gt;\s?(.*)$/);
		if( quote ) {
			flushPara();
			flushList();
			const quoted = [quote[1]];
			while( (i + 1 < lines.length)
				&& lines[i + 1].match(/^\s*&gt;\s?(.*)$/) ) {
				quoted.push(lines[++i].match(/^\s*&gt;\s?(.*)$/)[1]);
			}
			out.push(`<blockquote>${inline(quoted.join('<br>\n'))}</blockquote>`);
			continue;
		}

		// lists: consecutive items of the same kind
		const item = line.match(/^\s*([-*+]|\d+[.)])\s+(.*)$/);
		if( item ) {
			flushPara();
			const kind = /^\d/.test(item[1]) ? 'ol' : 'ul';
			if( list !== kind ) {
				flushList();
				out.push(`<${kind}>`);
				list = kind;
			}
			out.push(`<li>${inline(item[2])}</li>`);
			continue;
		}
		flushList();

		// plain paragraph line; single newlines become <br>
		para.push(line);
	}

	flushPara();
	flushList();
	flushTable();

	return out.join('\n');

}