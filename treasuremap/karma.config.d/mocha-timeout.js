// Mocha's default of 2 s per test is far too short for the heavier suites (crash sweeps, stress runs).
// The Gradle `useMocha { timeout }` setting only reaches the Node test task, so set it for Karma here.
config.client = config.client || {};
config.client.mocha = config.client.mocha || {};
config.client.mocha.timeout = 300000;

// Long tests print nothing for a while; do not let Karma give up on the browser meanwhile.
config.browserNoActivityTimeout = 600000;
