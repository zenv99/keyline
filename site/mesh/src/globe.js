import { geoOrthographic, geoPath, geoGraticule, geoCentroid, geoContains } from "d3-geo";
import { select } from "d3-selection";
import { drag } from "d3-drag";
import { feature } from "topojson-client";
import world from "world-atlas/countries-110m.json";

// Same table as the app (pc-android/.../KeylineMesh.kt MeshRegions). VERIFY against
// meshtastic.org/docs/configuration/region-by-country/ before each release.
const BANDS = {US:"902–928 MHz",EU_868:"868 MHz",EU_433:"433 MHz",ANZ:"915–928 MHz",NZ_865:"864–868 MHz",IN:"865–867 MHz",
  KR:"920–923 MHz",TW:"920–925 MHz",TH:"920–925 MHz",RU:"868.7–869.2 MHz",MY_919:"919–924 MHz",MY_433:"433–435 MHz",
  SG_923:"917–925 MHz",UA_868:"868–868.6 MHz",UA_433:"433–434.7 MHz",CN:"470–510 MHz",JP:"920.8–927.8 MHz",
  PH_915:"915 MHz",PH_868:"868 MHz",PH_433:"433 MHz"};
// ISO 3166-1 numeric (world-atlas ids) -> [name, region codes]
const C = {"608":["Philippines",["PH_915","PH_868","PH_433"]],"360":["Indonesia",[]],"764":["Thailand",["TH"]],
  "458":["Malaysia",["MY_919","MY_433"]],"702":["Singapore",["SG_923"]],"392":["Japan",["JP"]],"410":["South Korea",["KR"]],
  "158":["Taiwan",["TW"]],"156":["China",["CN"]],"356":["India",["IN"]],"036":["Australia",["ANZ"]],
  "554":["New Zealand",["ANZ","NZ_865"]],"840":["United States",["US"]],"124":["Canada",["US"]],"076":["Brazil",["ANZ"]],
  "826":["United Kingdom",["EU_868","EU_433"]],"276":["Germany",["EU_868","EU_433"]],"250":["France",["EU_868","EU_433"]],
  "724":["Spain",["EU_868","EU_433"]],"380":["Italy",["EU_868","EU_433"]],"528":["Netherlands",["EU_868","EU_433"]],
  "804":["Ukraine",["UA_868","UA_433"]]};

// Live nodes: nodes.json next to this page ([{lat, lon, seen}], rounded to ~1 km, only nodes whose owners turned on
// map reporting). Override with window.KEYLINE_NODES_URL (same origin only: the CSP allows connect-src 'self').
const NODES_URL = window.KEYLINE_NODES_URL || "nodes.json"; // same origin: built by .github/workflows/mesh-map.yml

const countries = feature(world, world.objects.countries).features;
const svg = select("#globe"), W = 640, H = 640;
const proj = geoOrthographic().scale(300).translate([W/2, H/2]).rotate([-121, -10]).clipAngle(90); // start over the Philippines
const path = geoPath(proj);
svg.attr("viewBox", `0 0 ${W} ${H}`);
svg.append("circle").attr("class","sea").attr("cx",W/2).attr("cy",H/2).attr("r",300);
svg.append("path").datum(geoGraticule()()).attr("class","grat");
const land = svg.append("g").selectAll("path").data(countries).join("path")
  .attr("class", d => C[d.id] ? "land known" : "land")
  .on("click", (e, d) => pick(d));
const nodesG = svg.append("g");
let nodes = [], selected = null;

function render() {
  svg.selectAll(".grat").attr("d", path);
  land.attr("d", path).classed("sel", d => d === selected);
  nodesG.selectAll("circle").data(nodes).join("circle").attr("r", 1.6).attr("class","node")
    .attr("transform", d => { const p = proj([d.lon, d.lat]); return p ? `translate(${p})` : "translate(-99,-99)"; })
    .attr("display", d => { const r = proj.rotate(); const c = [-r[0], -r[1]];
      return geoContains({type:"Sphere"}, [d.lon,d.lat]) && distance(c,[d.lon,d.lat]) < 90 ? null : "none"; });
}
function distance(a, b) { const R = Math.PI/180; const s = Math.sin, co = Math.cos;
  return Math.acos(Math.min(1, s(a[1]*R)*s(b[1]*R) + co(a[1]*R)*co(b[1]*R)*co((a[0]-b[0])*R))) / R; }

svg.call(drag().on("drag", e => { const r = proj.rotate(), k = 0.25;
  proj.rotate([r[0] + e.dx * k, Math.max(-80, Math.min(80, r[1] - e.dy * k))]); render(); }));

function pick(d) {
  selected = d; const info = C[d.id]; const name = info ? info[0] : (d.properties && d.properties.name) || "This country";
  const c = geoCentroid(d); spinTo([-c[0], -c[1]]);
  const regs = info ? info[1] : null;
  const el = document.getElementById("panel");
  let band;
  if (!regs) band = `<p class="warn">KeyLine doesn't have a confirmed band for ${esc(name)} yet. Check your local radio rules before you transmit.</p>`;
  else if (!regs.length) band = `<p class="warn">No confirmed Meshtastic band for ${esc(name)} yet. Check your local radio rules before you transmit.</p>`;
  else band = `<p class="band">Use <b>${BANDS[regs[0]]}</b>${regs.length > 1 ? " · also " + regs.slice(1).map(r => BANDS[r]).join(", ") : ""}</p>`;
  const near = nodes.length ? nodes.filter(n => geoContains(d, [n.lon, n.lat])).length : null;
  el.innerHTML = `<h2>${esc(name)}</h2>${band}
    ${near === null ? "" : `<p class="near"><b>${near}</b> public nodes on the map here</p>`}
    <ol><li>Get a radio: starter board, pocket unit or solar rooftop node.</li>
    <li>In the radio's companion app, choose the ${regs && regs.length ? "<b>" + BANDS[regs[0]] + "</b> option" : "region"} for your country.</li>
    <li>Turn on map reporting if you want your node on the map.</li></ol>
    <p><a class="btn" href="https://meshtastic.org/docs/hardware/devices/" rel="noopener noreferrer">See compatible radios</a>
    <a class="btn ghost" href="https://meshtastic.org/docs/getting-started/initial-config/" rel="noopener noreferrer">Setup guide</a></p>`;
  render();
}
function spinTo(target) { const from = proj.rotate(), t0 = performance.now(), ms = 700;
  (function step(t) { const k = Math.min(1, (t - t0) / ms), e = k < .5 ? 2*k*k : 1 - Math.pow(-2*k + 2, 2) / 2;
    proj.rotate([from[0] + (target[0] - from[0]) * e, from[1] + (target[1] - from[1]) * e]); render(); if (k < 1) requestAnimationFrame(step); })(t0); }
function esc(s) { return String(s).replace(/[&<>"]/g, c => ({"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;"}[c])); }

// Country list for small countries the globe can't click (e.g. Singapore)
const sel = document.getElementById("country");
Object.entries(C).sort((a, b) => a[1][0].localeCompare(b[1][0])).forEach(([id, [n]]) => { const o = document.createElement("option"); o.value = id; o.textContent = n; sel.appendChild(o); });
sel.addEventListener("change", () => { const id = sel.value; const f = countries.find(x => x.id === id);
  pick(f || { id, properties: { name: C[id][0] }, type: "Feature", geometry: { type: "Point", coordinates: [103.8, 1.35] } }); });

render();
if (NODES_URL) fetch(NODES_URL, { credentials: "omit", referrerPolicy: "no-referrer" }).then(r => r.json())
  .then(list => { nodes = list.filter(n => Number.isFinite(n.lat) && Number.isFinite(n.lon));
    document.getElementById("count").textContent = nodes.length.toLocaleString() + " public nodes"; render(); })
  .catch(() => { document.getElementById("count").textContent = "Live node map coming soon"; });
else document.getElementById("count").textContent = "Live node map coming soon";

// Deep link: keyline.tech/mesh#608 opens with that country (ISO numeric) selected.
const h = (location.hash || "").slice(1);
if (h && C[h]) { sel.value = h; sel.dispatchEvent(new Event("change")); }
