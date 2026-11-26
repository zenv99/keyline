Fixtures produced by the real chat core (upstream v7.1.4 CLI build, same Haskell source and version as Keyline's
libsimplex.so, sha256 344e52fb4794bf86b0ec01534692f9b930de2c36b3af21dad45045e5af59f22f) by
REPO_ROOT_SCRIPTS_PLACEHOLDER/keyline-core-fixtures.sh: a brand-new profile, a fresh contact connected through a local
relay inside a private network namespace (nothing leaves the box), and a fresh group. The upstream CLI is NOT
Keyline-patched, so these fixtures are stricter than the shipped core (the team card still carries its original name).
KeylineCoreFreshProfileTest decodes them with the app's own JSON model and fails if any user-visible string the
Keyline UI would draw contains the upstream brand.

roundtrip-address.core / roundtrip-invitation.core: a contact address and a 1-time invitation made by the same core on a
local relay (scripts/keyline-core-fixtures.sh create). KeylineLinksTest checks their shared form has no upstream brand
and decodes byte-for-byte; it writes build/keyline-links/decoded-*.txt, and `scripts/keyline-core-fixtures.sh connect`
connects two fresh profiles with exactly those links (1.3.6 run: friend1 via invitation, friend2 via address, both
connected to zen).
