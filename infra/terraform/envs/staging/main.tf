# ordermanagement in the staging environment. Run from this directory:
#   terraform init -backend-config=../backend.hcl
#   terraform plan
# Kafka topics are managed over the MSK IAM listener, so plan and apply must run from inside the
# VPC (the CI runner in ecommerce-platform) or over the VPN.

terraform {
  required_version = ">= 1.10"
  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
    kafka = {
      source  = "Mongey/kafka"
      version = "~> 0.13"
    }
  }
  backend "s3" {
    key          = "services/ordermanagement/staging/terraform.tfstate"
    use_lockfile = true
    encrypt      = true
  }
}

variable "region" {
  description = "AWS region."
  type        = string
  default     = "us-east-1"
}

variable "state_bucket" {
  description = "S3 bucket holding Terraform state (created by ecommerce-platform/infra/terraform/bootstrap)."
  type        = string
}

provider "aws" {
  region = var.region
  default_tags {
    tags = { Project = "ecommerce", Service = "ordermanagement", Environment = "staging", ManagedBy = "terraform" }
  }
}

data "terraform_remote_state" "platform" {
  backend = "s3"
  config = {
    bucket = var.state_bucket
    key    = "platform/staging/terraform.tfstate"
    region = var.region
  }
}

provider "kafka" {
  bootstrap_servers = split(",", data.terraform_remote_state.platform.outputs.msk_bootstrap_brokers_iam)
  tls_enabled       = true
  sasl_mechanism    = "aws-iam"
  sasl_aws_region   = var.region
}

module "service" {
  source = "../../modules/service"

  service_name = "ordermanagement"
  environment  = "staging"
  platform     = data.terraform_remote_state.platform.outputs.service_inputs

  produced_topics = [
    { name = "orders.v1", partitions = 6 },
    { name = "inventory.commands.v1", partitions = 6 },
    { name = "payments.commands.v1", partitions = 6 },
  ]
  consumed_topics = ["carts.v1", "products.v1", "inventory.v1", "payments.v1"]

  topic_replication_factor = 3
  db_instance_class        = "db.t4g.small"
  db_multi_az              = false
  db_backup_retention_days = 7
  db_deletion_protection   = true
}

output "database_jdbc_url" {
  value = module.service.database_jdbc_url
}

output "database_secret_arn" {
  value = module.service.database_secret_arn
}

output "pod_role_arn" {
  value = module.service.pod_role_arn
}
