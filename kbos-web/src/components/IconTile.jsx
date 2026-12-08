//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

/**
 * A gradient app tile with a glyph, in the spirit of the reference
 * dock; the app registry picks the tile tone (charcoal for the apps).
 * size: "desktop" | "dock" | "title" | "small".
 */
export default function IconTile(
	{
		icon,
		size = 'desktop',
	}
) {

	return (
		<span className={`icon-tile icon-${size} tile-${icon.tone ?? 'blue'}`}>
			{icon.glyph ?? null}
		</span>
	);

}