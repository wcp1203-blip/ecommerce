# Terraform state 存在 Cloudflare R2（S3 相容）的私有 bucket。
# state 會包含 IP、資源 ID 等資訊，bucket 絕對不能公開。
#
# 連線資訊不寫在這裡，用環境變數給（本機和 CI 都一樣）：
#   AWS_ACCESS_KEY_ID / AWS_SECRET_ACCESS_KEY  R2 的 API token（只給這個 bucket 讀寫權限）
#   AWS_ENDPOINT_URL_S3                       https://<Cloudflare 帳號 ID>.r2.cloudflarestorage.com
terraform {
  backend "s3" {
    bucket = "ecommerce-tfstate"
    key    = "staging/terraform.tfstate"
    region = "auto" # R2 沒有 region，固定填 auto

    # R2 不是 AWS，跳過 AWS 專屬的檢查
    skip_credentials_validation = true
    skip_metadata_api_check     = true
    skip_region_validation      = true
    skip_requesting_account_id  = true
    skip_s3_checksum            = true
    use_path_style              = true

    # 用 R2 上的 .tflock 檔鎖住 state，避免兩個人同時 apply。
    # CI 另外用 concurrency 確保一次只有一個 plan/apply 在跑。
    use_lockfile = true
  }
}
