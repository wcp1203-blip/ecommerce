terraform {
  # 和 CI（.github/workflows/terraform.yml）用的版本一致
  required_version = "~> 1.17"

  required_providers {
    cloudflare = {
      source  = "cloudflare/cloudflare"
      version = "~> 5.0"
    }
    # #107 選好 VPS 廠商後，在這裡加它的 provider
  }
}

# token 從環境變數 CLOUDFLARE_API_TOKEN 讀，不寫在程式碼裡。
# 權限只給這個 zone 的 DNS、Zone Settings、Firewall（見 #106）。
provider "cloudflare" {}
