# KeyLine mesh globe page (keyline.tech/mesh)

`../index.html` is one self-contained file: no CDN, no fonts, no trackers. The CSP only allows
`connect-src 'self'`, so the optional live-node layer must be served from keyline.tech itself.

Rebuild after editing `globe.js`:

    npm i d3-geo@3 d3-selection@3 d3-drag@3 topojson-client@3 world-atlas@2 esbuild
    npx esbuild globe.js --bundle --minify --format=iife --loader:.json=json --outfile=globe.min.js

then paste `globe.min.js` into the `<script>` block of `../index.html`.

Live nodes: `nodes.json` next to the page (built every 6 hours by `.github/workflows/mesh-map.yml` onto the `mesh-data` branch, together with a copy of this page). Override with `window.KEYLINE_NODES_URL` (same origin) returning `[{"lat":..,"lon":..}]`
built from the public Meshtastic MQTT feed (only nodes whose owners enabled map reporting; positions
rounded; honor removal requests). Unset = no network request at all.

The band table here must match `MeshRegions` in `pc-android/src/main/kotlin/pc/android/home/KeylineMesh.kt`.
