# Topics this service publishes to. Partition count bounds consumer parallelism; messages are
# keyed by aggregate ID, so ordering per user, product or order is preserved.
resource "kafka_topic" "produced" {
  for_each = { for topic in var.produced_topics : topic.name => topic }

  name               = each.key
  partitions         = each.value.partitions
  replication_factor = var.topic_replication_factor

  config = {
    "cleanup.policy"      = "delete"
    "retention.ms"        = tostring(var.topic_retention_hours * 3600 * 1000)
    "min.insync.replicas" = tostring(min(2, var.topic_replication_factor))
  }
}

# Where messages go after repeated processing failures, one per consumed topic.
resource "kafka_topic" "dead_letter" {
  for_each = toset(local.dead_letter_topics)

  name               = each.key
  partitions         = 1
  replication_factor = var.topic_replication_factor

  config = {
    "cleanup.policy"      = "delete"
    "retention.ms"        = tostring(30 * 24 * 3600 * 1000)
    "min.insync.replicas" = tostring(min(2, var.topic_replication_factor))
  }
}
