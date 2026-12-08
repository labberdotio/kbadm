//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

// Monaco - the editor inside VS Code - is heavy, so it is only loaded
// the first time the Editor app opens: this module is the entry of
// that dynamic import. It points MonacoEnvironment at the Vite-
// bundled editor worker so the language services run off the main
// thread, exactly like they do in VS Code.

// monaco's package exports map rewrites `monaco-editor/<path>` onto
// its esm tree, so the worker is imported without the esm/vs prefix
import editorWorker from 'monaco-editor/editor/editor.worker?worker';

self.MonacoEnvironment = {
	getWorker: () => new editorWorker(),
};

export * as monaco from 'monaco-editor';