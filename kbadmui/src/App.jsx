import React from 'react';

import ChatLauncher from './components/ChatLauncher';
import { useKbContext } from './kbContext';

/*
 * App
 *
 * The app-wide wrapper shared by every view: it renders the routed view
 * as its children plus the floating chat launcher and the slide-out chat
 * panel, so the knowledge-base assistant is reachable from every view.
 * The launcher targets the kb the routed view selected (KbContext).
 */
const App = ({ children, kbBaseUrl }) => {
	const { kbNames, selectedKb } = useKbContext();

	return (
		<>
			{children}
			{/* floating chat launcher + slide-out panel, app-wide */}
			<ChatLauncher kbBaseUrl={kbBaseUrl} kbName={selectedKb} kbNames={kbNames} />
		</>
	);
};

export default App;