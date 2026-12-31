/*
 * Runtime configuration for the kbadm knowledge-base service base URL.
 *
 * Resolution precedence:
 *   1. window._env_.REACT_APP_KB_BASE_URL   runtime env-config.js (container -e)
 *   2. process.env.REACT_APP_KB_BASE_URL    CRA build-time inlining
 *   3. DEFAULT_KB_BASE_URL                  code fallback, local dev default
 *
 * The value is the kbadm app root INCLUDING its /llm servlet context
 * path, e.g. http://localhost:8080/llm or http://<kbadm-host>:8080/llm.
 */

export const DEFAULT_KB_BASE_URL = 'http://localhost:8080/llm';

export function resolveKbBaseUrl() {
  const env = (typeof window !== 'undefined' && window._env_) || {};
  return env.REACT_APP_KB_BASE_URL || process.env.REACT_APP_KB_BASE_URL || DEFAULT_KB_BASE_URL;
}