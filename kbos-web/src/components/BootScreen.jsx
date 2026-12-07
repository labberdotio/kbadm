//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useOS } from '../store/os';
import Clock from './Clock';

/**
 * The welcome screen: a big clock over the wallpaper, a seed pill and
 * a hint. Click or press any key to enter the desktop.
 */
export default function BootScreen() {

	const setBooted = useOS((s) => s.setBooted);
	const date = new Date().toLocaleDateString('en-US', {
		weekday: 'long',
		month: 'long',
		day: 'numeric',
	});

	return (
		<div
			className="boot"
			onClick={setBooted}
		>
			<Clock format="big" />
			<div className="boot-date">{date}</div>
			<div className="boot-seed">
				<span className="boot-seed-star">✦</span>
				kbos · host: {location.hostname || 'localhost'}
			</div>
			<div className="boot-hint">Click or press any key to enter</div>
		</div>
	);

}