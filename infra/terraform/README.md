# Terraform（基礎設施即程式碼）

DNS、防火牆、VPS 這些設定都寫在這裡，改動一律開 PR，CI 會把 `terraform plan` 貼到 PR 留言，review 過才套用。整體規劃見 #118。

```
infra/terraform/
  .tflint.hcl
  staging/
    backend.tf                 state 存在 Cloudflare R2（私有 bucket ecommerce-tfstate）
    providers.tf               Terraform 和 provider 版本
    main.tf                    資源（#107 VPS、防火牆，#32 DNS 會加在這個目錄）
    outputs.tf
    terraform.tfvars.example   複製成 terraform.tfvars 再填值（不會被 commit）
    .terraform.lock.hcl        provider 版本鎖定，要 commit
```

## 流程

1. 開分支改 `infra/terraform/**`，開 PR
2. CI 跑 `fmt`、`validate`、`tflint`、`trivy config`，再把 plan 貼到 PR 留言
3. review plan，確認只改到預期的東西後合併
4. Actions → **Terraform** → Run workflow（分支選 main），在 `staging` 環境核准後才會 apply

> 原則上只透過 CI apply。本機只跑 `plan`，避免兩邊的狀態對不上。

## 在本機跑 plan

需要 Terraform 1.17（或用 Docker：`hashicorp/terraform:1.17.3`）。金鑰向潘拿，只放環境變數，不要寫進檔案。

```bash
cd infra/terraform/staging
export CLOUDFLARE_API_TOKEN=...
export AWS_ACCESS_KEY_ID=...          # R2 API token
export AWS_SECRET_ACCESS_KEY=...
export AWS_ENDPOINT_URL_S3=https://<Cloudflare 帳號 ID>.r2.cloudflarestorage.com
terraform init
terraform plan
```

只想檢查語法（不需要任何金鑰）：

```bash
terraform init -backend=false
terraform fmt -check -recursive ..
terraform validate
```

## 第一次設定（只做一次）

1. Cloudflare → R2 → 建立 bucket `ecommerce-tfstate`（**不要**開 public access）
2. R2 → Manage API tokens → 建立 token，權限 **Object Read & Write**，只限 `ecommerce-tfstate`
3. Cloudflare → My Profile → API Tokens → 建立 token，只給這個 zone 的 DNS Edit、Zone Settings Edit、Firewall Services Edit
4. GitHub → Settings → Secrets and variables → Actions，加入
   `CLOUDFLARE_API_TOKEN`、`R2_ACCESS_KEY_ID`、`R2_SECRET_ACCESS_KEY`、`R2_ACCOUNT_ID`
5. GitHub → Settings → Environments → 建立 `staging`，勾 Required reviewers
