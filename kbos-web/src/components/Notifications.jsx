//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useOS } from '../store/os';

/**
 * Notification cards stacked in the top right corner, sliding in and
 * fading away on their own after a few seconds.
 */
export default function Notifications() {

	const notifications = useOS((s) => s.notifications);
	const dismiss = useOS((s) => s.dismissNotification);

	if( notifications.length === 0 ) {
		return null;
	}

	return (
		<div className="notifications">
			{notifications.map((n) => (
				<div
					key={n.id}
					className="notification"
					onClick={() => dismiss(n.id)}
				>
					<div className="notification-title">{n.title}</div>
					{ n.body && (
						<div className="notification-body">{n.body}</div>
					) }
				</div>
			))}
		</div>
	);

}