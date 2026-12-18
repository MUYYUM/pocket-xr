# PC helper protocol v2

Port 47610 (TCP), one JSON object per line. v2 changes how a paired phone proves who it is: after pairing, its token
no longer travels over the network.

1. Phone: `{"op":"hello","v":2}`
2. Helper: `{"ok":true,"v":2,"nonce":"<32 hex digits, fresh each connection>"}`
3. Phone, on the same connection:
   `{"v":2,"id":"<SHA-256 hex of the token>","body":"<the v1 request as a JSON string, without token>","auth":"<HMAC-SHA256 hex>"}`
   where `auth` = HMAC-SHA256(key = token as UTF-8, message = nonce + "\n" + body as UTF-8). `body` is signed as the exact
   string sent, so neither side has to re-serialise JSON.
4. Helper: checks `auth` (constant-time compare), then answers `body` exactly as v1 would with that token.

Pairing (`{"op":"pair","phone"}`) is unchanged: it needs a Yes on the PC and returns the token.

Compatibility:
- An older helper answers `hello` without `nonce`; the phone then sends the v1 request (token in the line).
- Once a helper has answered v2, the phone never sends that PC's token in a v1 request again.
- Once a phone has signed a v2 request, the helper refuses that phone's bare token (`{"ok":false,"why":"update Pocket XR"}`).

Test vector (all implementations check it): token `0123456789abcdef0123456789abcdef`, nonce
`00112233445566778899aabbccddeeff`, body `{"op":"status"}` give
id `3eb1bd439947eb762998e566ccc2e099c791118b2f40579cc4f7da2b5061b7f9` and
auth `7b5aa916a838a81cbd3415c3357c4dc0a3b964540b6dce70c7ab6ab975b092f8`.

Speaks v2 so far: Android app (PcVrHelper), Windows PC helper, Linux/macOS Python helper (pc-helper/unix).
