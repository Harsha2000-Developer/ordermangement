# Resources shared by all environments: the container image repository. The same image (tagged
# with the git commit SHA) is promoted from dev to staging to prod, so it is built only once.

terraform {
  required_version = ">= 1.10"
  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
  }
  backend "s3" {
    key          = "services/ordermanagement/shared/terraform.tfstate"
    use_lockfile = true
    encrypt      = true
  }
}

provider "aws" {
  region = var.region
  default_tags {
    tags = { Project = "ecommerce", Service = "ordermanagement", ManagedBy = "terraform" }
  }
}

variable "region" {
  description = "AWS region."
  type        = string
  default     = "us-east-1"
}

resource "aws_ecr_repository" "this" {
  name                 = "ecommerce/ordermanagement"
  image_tag_mutability = "IMMUTABLE"

  image_scanning_configuration {
    scan_on_push = true
  }

  encryption_configuration {
    encryption_type = "KMS"
  }
}

resource "aws_ecr_lifecycle_policy" "this" {
  repository = aws_ecr_repository.this.name
  policy = jsonencode({
    rules = [{
      rulePriority = 1
      description  = "Keep the 100 most recent images"
      selection    = { tagStatus = "any", countType = "imageCountMoreThan", countNumber = 100 }
      action       = { type = "expire" }
    }]
  })
}

output "repository_url" {
  description = "Push images here; also the Helm value image.repository."
  value       = aws_ecr_repository.this.repository_url
}
