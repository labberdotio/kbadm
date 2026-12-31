import { createContext, useContext } from 'react';

/*
 * KbContext
 *
 * The knowledge-base selection shared between the routed views and the
 * app-wide chat launcher: which kb is selected, and the names of all
 * configured kbs. The views provide it around their content; the chat
 * launcher consumes it to target the assistant at the selected kb.
 */

export const KbContext = createContext({ kbNames: [], selectedKb: null });

export const useKbContext = () => useContext(KbContext);