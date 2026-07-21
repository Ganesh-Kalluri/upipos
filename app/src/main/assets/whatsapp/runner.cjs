console.log("[Runner] Node.js process initialized successfully.");
console.log("[Runner] Node version: " + process.version);
console.log("[Runner] Platform: " + process.platform + " / Arch: " + process.arch);

// 1) Polyfill TextDecoder for Node.js compiled without ICU
(function() {
    const NativeTextDecoder = global.TextDecoder;
    if (NativeTextDecoder) {
        global.TextDecoder = function TextDecoder(label, options) {
            var opts = options;
            if (opts && typeof opts === 'object') {
                opts = Object.assign({}, options);
                delete opts.fatal;
            }
            return new NativeTextDecoder(label, opts);
        };
        global.TextDecoder.prototype = NativeTextDecoder.prototype;
        console.log("[Runner] Polyfilled global.TextDecoder (removed ICU fatal option requirement).");
    }
})();

// 2) Polyfill globalThis.crypto / global.crypto for Web Crypto API
(function() {
    try {
        const nodeCrypto = require('crypto');
        const webCrypto = nodeCrypto.webcrypto || nodeCrypto;

        if (!globalThis.crypto) {
            globalThis.crypto = webCrypto;
            console.log("[Runner] Polyfilled globalThis.crypto with node:crypto webcrypto.");
        }
        if (!global.crypto) {
            global.crypto = globalThis.crypto;
        }
        if (globalThis.crypto && !globalThis.crypto.subtle && nodeCrypto.webcrypto) {
            globalThis.crypto.subtle = nodeCrypto.webcrypto.subtle;
        }
    } catch (e) {
        console.error("[Runner] Error polyfilling webcrypto:", e.message);
    }
})();

// Keep the Node event loop alive indefinitely
var keeper = setInterval(function() {
    // Keep alive
}, 10000);

process.on('uncaughtException', function(err) {
    console.error("[Runner] UNCAUGHT EXCEPTION MESSAGE:", err ? err.message : err);
    console.error("[Runner] UNCAUGHT EXCEPTION STACK:", err ? err.stack : "no stack");
});

process.on('unhandledRejection', function(reason) {
    console.error("[Runner] UNHANDLED REJECTION:", reason ? (reason.stack || reason) : reason);
});

try {
    console.log("[Runner] Requiring server.cjs...");
    require('./server.cjs');
    console.log("[Runner] server.cjs loaded & listening on port 4445!");
} catch (e) {
    console.error("[Runner] ERROR REQUIRING SERVER.CJS MESSAGE:", e ? e.message : e);
    console.error("[Runner] ERROR REQUIRING SERVER.CJS STACK:", e ? e.stack : "no stack");
}
