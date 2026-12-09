//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useState } from 'react';

const PAGES = [
	{
		id: 'welcome',
		label: 'Welcome',
		title: 'Welcome to KBOS',
		body: (
			<>
				<p>
					A whole knowledge-base operating system in a browser tab.
					Knowledge bases are drives; their documents are files; the
					Terminal is a conversation with the model behind them.
				</p>
				<div className="guide-callout">
					<strong>✦ How the pieces fit.</strong> KBOS talks to the
					kbadm Spring Boot app: <code>GET /api/kbs</code> lists the
					 drives, <code>GET /api/kbs/&#123;kb&#125;/documents</code> lists
					their files, and <code>POST /api/chat/stream</code> streams
					the chat answers. When the backend is not reachable, KBOS
					grows a demo world so everything stays explorable.
				</div>
				<h4>Start here</h4>
				<ul>
					<li>Double-click a drive icon on the desktop, or use the dock (its side is set in Settings).</li>
					<li>Folder icons next to the drives open the documents recent chats cited — the trail from an answer back to its sources.</li>
					<li><kbd>Ctrl</kbd>+<kbd>Space</kbd> opens the launcher — apps and knowledge bases in one list.</li>
					<li>Drag windows by their title bar; double-click the title bar to maximise; grab the bottom-right corner to resize.</li>
					<li>Right-click the desktop for wallpaper and shortcuts.</li>
				</ul>
			</>
		),
	},
	{
		id: 'files',
		label: 'Files',
		title: 'The Files app',
		body: (
			<>
				<p>
					Files shows the knowledge bases as drives in the sidebar and
					their registered documents in the grid, Finder-style. Each
					document tile carries its validator verdict — Complete,
					Inconsistent, Failed — straight from the document
					lifecycle.
				</p>
				<ul>
					<li><strong>Open</strong> or double-click a document to open it in Notes; the context menu also opens it into the Editor or Vmax app — one window per document, like any OS.</li>
					<li><strong>Delete</strong> removes the document: its chunk links, its vector rows and its document row.</li>
					<li><strong>Ask</strong> opens a Terminal already pointed at that knowledge base.</li>
				</ul>
			</>
		),
	},
	{
		id: 'notes',
		label: 'Notes',
		title: 'The Notes app',
		body: (
			<>
				<p>
					Notes views and edits one document at a time. The text is
					reconstructed from the document's stored chunks, ordered by
					chunk index. Opened with no document, it composes one:
					type the title into the title bar, pick the knowledge
					base and write.
				</p>
				<p>
					Saving (<kbd>Ctrl</kbd>+<kbd>S</kbd>) goes through the full
					document lifecycle: the backend reconciles the stored
					chunks against your edit, drops drifted or broken chunk
					sets, re-ingests what changed and re-validates — so the
					document row and its vectors never drift apart.
				</p>
				<ul>
					<li>The title bar carries the document's name, the KB it lives in, its lifecycle status and the Save button.</li>
					<li>While composing, the title bar's title is an editable field naming the document the first save creates.</li>
					<li>Closing a window with unsaved changes asks first.</li>
				</ul>
			</>
		),
	},
	{
		id: 'editor',
		label: 'Editor',
		title: 'The Editor app',
		body: (
			<>
				<p>
					Editor is the Monaco editor from VS Code, on the
					knowledge bases' documents: line numbers, find and
					replace, and syntax highlighting picked from the
					document's file extension.
				</p>
				<ul>
					<li>Each window is bound to one document — open one from the Files app. Opened with no document it composes a new one: type the title into the title bar, pick the KB and write.</li>
					<li>
						Saving (<kbd>Ctrl</kbd>+<kbd>S</kbd>) runs the same
						document lifecycle as Notes — the edit is re-ingested
						and the vectors reconciled.
					</li>
					<li>
						Monaco is only fetched the first time the app opens,
						so the rest of the desktop stays light.
					</li>
				</ul>
			</>
		),
	},
	{
		id: 'vmax',
		label: 'Vmax',
		title: 'The Vmax app',
		body: (
			<>
				<p>
					Vmax is a vi/vim clone: the Monaco editor from VS Code
					with vim keybindings on top. The current mode shows in
					the status line — <code>--NORMAL--</code>,
					<code>--INSERT--</code>, <code>--VISUAL--</code> — and
					the cmdline takes <code>:commands</code>.
				</p>
				<ul>
					<li>
						Saving runs the same document lifecycle as Notes and
						the Editor: <code>:w</code> or
						<kbd>Ctrl</kbd>+<kbd>S</kbd> re-ingests the edit and
						reconciles the vectors.
					</li>
					<li>
						One document per window, like the Editor app — open one
						from Files; opened with no document it composes a new
						one.
					</li>
					<li>
						Monaco and the vim bindings are only fetched the first
						time the app opens.
					</li>
				</ul>
			</>
		),
	},
	{
		id: 'terminal',
		label: 'Terminal',
		title: 'The Terminal',
		body: (
			<>
				<p>
					The Terminal is a chat interface. Anything that is not a
					command is sent to the knowledge base selected in the
					input row and streamed back token by token; the model's
					reasoning, when it emits any, appears dimmed above the
					answer.
				</p>
				<ul>
					<li>Each terminal keeps its chat id, so the conversation continues with its stored history.</li>
					<li>
						Answers grounded in documents show <em>source
						chips</em> underneath: click one to open the document,
						<em>show all</em> to list them all in Files.
					</li>
					<li><code>help</code> lists the local commands: apps, open, kbs, use, clear, date, echo, exit.</li>
					<li><kbd>Ctrl</kbd>+<kbd>C</kbd> stops a generation mid-stream.</li>
				</ul>
			</>
		),
	},
	{
		id: 'agent',
		label: 'Agent',
		title: 'The Agent app',
		body: (
			<>
				<p>
					The Agent is the conversation surface, styled after the
					OpenCode terminal: your message shows as a block with a
					magenta edge, the answer streams in below it, and a
					reasoning model&rsquo;s chain of thought appears as a
					dim, collapsible block instead of mixing into the
					answer.
				</p>
				<ul>
					<li>
						The selector picks the knowledge base the agent
						answers from; the chat id is remembered per KB, so
						the conversation continues with its stored history.
					</li>
					<li>
						Expand a <em>thought</em> block to read the
						model&rsquo;s reasoning before the answer.
					</li>
					<li>
						Unlike the Terminal, the Agent keeps one
						conversation per window — ask follow-ups without
						repeating yourself.
					</li>
					<li>
						Answers grounded in documents carry their
						citations in the message: chips under the
						answer&rsquo;s text - a chip opens the document,
						<em>show all</em> opens them in Files.
					</li>
				</ul>
			</>
		),
	},
	{
		id: 'messages',
		label: 'Messages',
		title: 'The Messages app',
		body: (
			<>
				<p>
					Messages is the browser for the knowledge base&rsquo;s
					stored conversations, macOS Messages-style: the list
					of sessions in a sidebar on the left, the picked
					thread in the chat window.
				</p>
				<ul>
					<li>
						Pick a conversation to restore its stored history -
						including the model&rsquo;s reasoning blocks - and
						send to continue it.
					</li>
					<li>
						<strong>+ New chat</strong> starts an empty thread;
						the first message gets a fresh conversation.
					</li>
					<li>
						The title-bar selector picks the KB whose
						conversations are listed; the newest opens first.
					</li>
					<li>
						Restored answers carry their citations as chips
						under the text, like the Agent&rsquo;s.
					</li>
				</ul>
			</>
		),
	},
	{
		id: 'calendar',
		label: 'Calendar',
		title: 'The Calendar app',
		body: (
			<>
				<p>
					The Calendar shows a knowledge base&rsquo;s documents on
					the days they were created or modified, in a macOS-style
					month view. Each document lands on its created day and,
					when it differs, on its modified day.
				</p>
				<ul>
					<li><strong>Double-click</strong> a document pill to open it in Notes.</li>
					<li>Navigate months with the arrows, or jump back with <strong>Today</strong>.</li>
					<li>
						Blue dots mark created documents, magenta dots
						mark modifications; days with more events than fit
						collapse into a <em>+N more</em> line.
					</li>
				</ul>
			</>
		),
	},
	{
		id: 'settings',
		label: 'Settings',
		title: 'Settings',
		body: (
			<>
				<p>
					Settings configures your session and the look and feel:
					the default knowledge base the chat talks to, the theme
					(light or dark), the wallpaper and the accent colour.
					Everything is stored in this browser only.
				</p>
				<p>
					The knowledge base table is a read-only view of the server's
					config: which endpoint, vector store and text splitter each
					KB binds.
				</p>
			</>
		),
	},
	{
		id: 'shortcuts',
		label: 'Shortcuts',
		title: 'Keyboard shortcuts',
		body: (
			<ul>
				<li><kbd>Ctrl</kbd>+<kbd>Space</kbd> — open / close the launcher</li>
				<li><kbd>Esc</kbd> — close the launcher or a context menu</li>
				<li><kbd>Ctrl</kbd>+<kbd>S</kbd> — save the document in Notes, the Editor or Vmax</li>
				<li><kbd>Ctrl</kbd>+<kbd>C</kbd> — stop a streaming chat answer in the Terminal</li>
				<li><kbd>Esc</kbd> — dismiss the unsaved-changes dialog</li>
				<li>Double-click a title bar — maximise / restore a window</li>
			</ul>
		),
	},
];

/**
 * Guide: the in-OS documentation, pages in a sidebar like the
 * reference.
 */
export default function GuideApp() {

	const [page, setPage] = useState(PAGES[0].id);
	const current = PAGES.find((p) => p.id === page) ?? PAGES[0];

	return (
		<div className="app guide">
			<div className="guide-sidebar">
				{PAGES.map((p) => (
					<button
						key={p.id}
						className={`guide-page-button ${p.id === page ? 'active' : ''}`}
						onClick={() => setPage(p.id)}
					>
						{p.label}
					</button>
				))}
			</div>
			<div className="guide-content">
				<h2>{current.title}</h2>
				{current.body}
			</div>
		</div>
	);

}