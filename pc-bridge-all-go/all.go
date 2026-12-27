// Package klbridges pulls the WhatsApp, Meta, Google Messages and Slack engines
// into one gomobile bind so the APK contains a single libgojni.so.
package klbridges

import (
	_ "klwhatsapp"
	_ "klmeta"
	_ "klgmessages"
	_ "klslack"
)
