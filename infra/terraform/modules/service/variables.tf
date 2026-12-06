variable "service_name" {
  description = "Service name; used for the database, IAM role, Kubernetes service account and consumer group."
  type        = string
}

variable "environment" {
  description = "Environment name: dev, staging or prod."
  type        = string

  validation {
    condition     = contains(["dev", "staging", "prod"], var.environment)
    error_message = "environment must be dev, staging or prod."
  }
}

variable "kubernetes_namespace" {
  description = "Namespace the service runs in."
  type        = string
  default     = "ecommerce"
}

variable "platform" {
  description = "Outputs of the ecommerce-platform stack for this environment."
  type = object({
    vpc_id                     = string
    database_subnet_group_name = string
    eks_cluster_name           = string
    eks_node_security_group_id = string
    msk_cluster_arn            = string
  })
}

variable "produced_topics" {
  description = "Topics this service owns and publishes to. The service's Terraform creates them."
  type = list(object({
    name       = string
    partitions = optional(number, 6)
  }))
  default = []
}

variable "consumed_topics" {
  description = "Topics this service reads. A dead-letter topic <topic>.<service>.dlt is created for each."
  type        = list(string)
  default     = []
}

variable "topic_replication_factor" {
  description = "Replication factor for created topics."
  type        = number
  default     = 3
}

variable "topic_retention_hours" {
  description = "How long Kafka keeps messages."
  type        = number
  default     = 168
}

variable "db_instance_class" {
  description = "RDS instance class."
  type        = string
  default     = "db.t4g.micro"
}

variable "db_allocated_storage_gb" {
  description = "Initial storage in GiB; storage autoscaling grows it up to db_max_storage_gb."
  type        = number
  default     = 20
}

variable "db_max_storage_gb" {
  description = "Upper limit for storage autoscaling in GiB."
  type        = number
  default     = 100
}

variable "db_multi_az" {
  description = "Run a standby in a second availability zone."
  type        = bool
  default     = false
}

variable "db_backup_retention_days" {
  description = "Days of automated backups to keep."
  type        = number
  default     = 7
}

variable "db_deletion_protection" {
  description = "Block accidental deletion of the database."
  type        = bool
  default     = true
}

variable "tags" {
  description = "Extra tags for every resource."
  type        = map(string)
  default     = {}
}
