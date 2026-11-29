// Okio's JS artifact probes for the Node.js modules `path` and `os` inside guarded code. In a browser they do not exist,
// and that is the state Okio expects: do NOT stub them (an empty module makes `os.tmpdir()` blow up on FileSystem init).
// Only hide webpack's "Can't resolve" warnings about them.
config.ignoreWarnings = (config.ignoreWarnings || []).concat([
    { message: /Can't resolve '(path|os)'/ },
]);
