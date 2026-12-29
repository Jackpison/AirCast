# Third-party code

| Folder | Upstream | Licence | Changes |
|---|---|---|---|
| `uxplay-lib` | [FDH2/UxPlay](https://github.com/FDH2/UxPlay) `lib/`, commit `026f9ba` | GPL-3.0 (files LGPL-2.1+) | `mdnsd/dnssd_mdnsd.c`: mDNS host name comes from the device id, not `gethostname()` |
| `libplist` | [libimobiledevice/libplist](https://github.com/libimobiledevice/libplist) 2.6.0 | LGPL-2.1+ | C sources only, no changes |
| `openssl` | [OpenSSL](https://www.openssl.org/) 3.5 LTS | Apache-2.0 | Not in git. `build-openssl.sh` downloads, verifies and builds it |
