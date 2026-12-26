// Adapted from RuoYi-App config.js (MIT). See LICENSE-RuoYi-App.
let defaultBaseUrl = 'http://127.0.0.1:8080'
// #ifdef H5
defaultBaseUrl = '/api'
// #endif

// Node-based unit tests import the source directly without Vite substitution.
const configuredBaseUrl = typeof __CAMPUSAI_API_BASE_URL__ === 'string' ? __CAMPUSAI_API_BASE_URL__.trim() : ''
export default {
  baseUrl: (configuredBaseUrl || defaultBaseUrl).replace(/\/+$/, '')
}
