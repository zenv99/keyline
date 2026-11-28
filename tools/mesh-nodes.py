#!/usr/bin/env python3
"""KeyLine mesh map collector (runs on GitHub Actions, see .github/workflows/mesh-map.yml).

Listens to the public Meshtastic MQTT feed for a few minutes and keeps only MAP REPORTS: packets a node owner
sends on purpose when they turn on "map reporting". Privacy rules:
  - no node IDs, names, hardware or messages are stored, only a rounded position and the day it was seen;
  - positions are rounded to 0.01 degrees (about 1 km), or coarser if the owner chose a coarser precision;
  - nodes not seen for 7 days drop off. Anyone can be removed by turning map reporting off.

Usage: mesh-nodes.py <existing nodes.json or ""> <output nodes.json> [seconds]
"""
import json, math, os, sys, time, datetime

import paho.mqtt.client as mqtt
from meshtastic.protobuf import mqtt_pb2, mesh_pb2, portnums_pb2

BROKER, PORT = "mqtt.meshtastic.org", 1883
USER, PASS = "meshdev", "large4cats"          # the public read credentials Meshtastic publishes for this broker
TOPIC = "msh/+/2/map/#"
KEEP_DAYS = 7

def precision_deg(bits):
    """Meshtastic position_precision = number of kept bits of the 32-bit lat/lon integers; 0 or 32 = full."""
    if not bits or bits >= 32: return 0.0
    return (2 ** (32 - bits)) * 1e-7

def cell(lat, lon, prec):
    step = max(0.01, prec)
    r = lambda v: round(round(v / step) * step, 4)
    return r(lat), r(lon)

def main():
    old_path, out_path = sys.argv[1], sys.argv[2]
    seconds = int(sys.argv[3]) if len(sys.argv) > 3 else 600
    today = datetime.date.today()
    cells = {}
    if old_path and os.path.exists(old_path):
        try:
            for n in json.load(open(old_path)):
                seen = datetime.date.fromisoformat(n["seen"])
                if (today - seen).days <= KEEP_DAYS:
                    cells[(n["lat"], n["lon"])] = n["seen"]
        except Exception as e:
            print("old file unreadable, starting fresh:", e)
    got = {"msgs": 0, "reports": 0}

    def on_message(_c, _u, msg):
        got["msgs"] += 1
        try:
            env = mqtt_pb2.ServiceEnvelope(); env.ParseFromString(msg.payload)
            p = env.packet
            if not p.HasField("decoded") or p.decoded.portnum != portnums_pb2.PortNum.MAP_REPORT_APP: return
            mr = mqtt_pb2.MapReport(); mr.ParseFromString(p.decoded.payload)
            if not mr.latitude_i and not mr.longitude_i: return
            lat, lon = mr.latitude_i * 1e-7, mr.longitude_i * 1e-7
            if not (-90 <= lat <= 90 and -180 <= lon <= 180): return
            cells[cell(lat, lon, precision_deg(mr.position_precision))] = today.isoformat()
            got["reports"] += 1
        except Exception:
            pass

    c = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2, client_id="")
    c.username_pw_set(USER, PASS)
    c.on_message = on_message
    c.on_connect = lambda cl, u, f, rc, props=None: cl.subscribe(TOPIC)
    c.connect(BROKER, PORT, 60)
    c.loop_start(); time.sleep(seconds); c.loop_stop(); c.disconnect()

    nodes = [{"lat": la, "lon": lo, "seen": s} for (la, lo), s in sorted(cells.items())]
    json.dump(nodes, open(out_path, "w"), separators=(",", ":"))
    print(f"messages {got['msgs']}, map reports {got['reports']}, nodes kept {len(nodes)}")
    if got["msgs"] == 0: sys.exit("no MQTT traffic received")

if __name__ == "__main__":
    main()
