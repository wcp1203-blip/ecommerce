# Cloudflare 的 IP 範圍。
# #107 的 VPS 防火牆會用它：80、443 只允許 Cloudflare 連進來，
# Cloudflare 改 IP 時重新 apply 就會更新，不用手動維護清單。
data "cloudflare_ip_ranges" "this" {}
