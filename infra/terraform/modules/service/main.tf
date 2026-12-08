# Everything one service owns in one environment: its Postgres database, its Kafka topics and
# the IAM role its pods use. Shared infrastructure (VPC, EKS, MSK) comes from ecommerce-platform.

locals {
  name               = "${var.service_name}-${var.environment}"
  db_name            = replace(var.service_name, "-", "_")
  tags               = merge(var.tags, { Service = var.service_name, Environment = var.environment, ManagedBy = "terraform" })
  kafka_topic        = replace(var.platform.msk_cluster_arn, ":cluster/", ":topic/")
  kafka_group        = replace(var.platform.msk_cluster_arn, ":cluster/", ":group/")
  dead_letter_topics = [for topic in var.consumed_topics : "${topic}.${var.service_name}.dlt"]
}
