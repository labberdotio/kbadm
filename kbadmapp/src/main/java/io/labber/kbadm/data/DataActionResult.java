//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.data;

import java.util.List;

/** The committed result of applying a write action's plan. */
public record DataActionResult(
	String planId,
	String action,
	int applied,
	List<DataActionPlan.Change> changes
) {
}