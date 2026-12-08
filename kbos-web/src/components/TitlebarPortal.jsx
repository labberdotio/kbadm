//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useEffect, useState } from 'react';
import { createPortal } from 'react-dom';

/**
 * Renders children into the title bar slot of the given window - the
 * empty span WindowFrame leaves between the title and the traffic
 * buttons - so an app can keep its own controls (the editors' KB and
 * document pickers) in the title bar instead of spending a toolbar
 * row on them. The slot only exists once the window frame has been
 * committed, so the target is resolved in an effect.
 */
export default function TitlebarPortal(
	{
		winId,
		children,
	}
) {

	const [target, setTarget] = useState(null);

	useEffect(() => {
		setTarget(
			document.querySelector(`.titlebar-slot[data-slot="${winId}"]`)
		);
	}, [winId]);

	if( !target ) {
		return null;
	}
	return createPortal(children, target);

}