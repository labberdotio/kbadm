//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useEffect, useState } from 'react';

/**
 * Ticking clock. format: "time" (03:20), "menu" (Sun, Dec 6 03:20 PM)
 * or "big" (03:20 with hours:minutes split for the boot screen).
 */
export default function Clock(
	{
		format = 'menu',
	}
) {

	const [now, setNow] = useState(() => new Date());

	useEffect(() => {
		const timer = setInterval(() => setNow(new Date()), 1000);
		return () => clearInterval(timer);
	}, []);

	const pad = (n) => String(n).padStart(2, '0');

	if( format === 'big' ) {
		return (
			<div className="boot-clock">
				{pad(now.getHours())}:{pad(now.getMinutes())}
			</div>
		);
	}

	if( format === 'menu' ) {
		return (
			<span className="menubar-clock">
				{now.toLocaleDateString('en-US', {
					weekday: 'short',
					month: 'short',
					day: 'numeric',
				})}{' '}
				{pad(now.getHours()) > 12
					? pad(now.getHours() - 12)
					: pad(now.getHours())}:{pad(now.getMinutes())}{' '}
				{now.getHours() >= 12 ? 'PM' : 'AM'}
			</span>
		);
	}

	return <span>{pad(now.getHours())}:{pad(now.getMinutes())}</span>;

}