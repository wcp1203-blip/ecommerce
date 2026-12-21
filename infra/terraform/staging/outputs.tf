output "cloudflare_ipv4_cidrs" {
  description = "Cloudflare 的 IPv4 範圍（給 #107 防火牆用）"
  value       = data.cloudflare_ip_ranges.this.ipv4_cidrs
}

# #107 會在這裡輸出 VPS IP，給 Ansible（#108）產生 inventory
