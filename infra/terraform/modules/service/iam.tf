# IAM role for the service's pods, bound through EKS Pod Identity. It grants exactly the Kafka
# access the service needs: write its own topics, read the topics it consumes, use its own
# consumer group. Database credentials are read by External Secrets, not by this role.

data "aws_iam_policy_document" "pod_trust" {
  statement {
    actions = ["sts:AssumeRole", "sts:TagSession"]
    principals {
      type        = "Service"
      identifiers = ["pods.eks.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "pod" {
  name               = "${local.name}-pod"
  assume_role_policy = data.aws_iam_policy_document.pod_trust.json
  tags               = local.tags
}

data "aws_iam_policy_document" "kafka" {
  statement {
    sid       = "Connect"
    actions   = ["kafka-cluster:Connect", "kafka-cluster:DescribeCluster"]
    resources = [var.platform.msk_cluster_arn]
  }

  dynamic "statement" {
    for_each = length(var.produced_topics) + length(local.dead_letter_topics) > 0 ? [1] : []
    content {
      sid     = "WriteOwnTopics"
      actions = ["kafka-cluster:DescribeTopic", "kafka-cluster:WriteData"]
      resources = concat(
        [for topic in var.produced_topics : "${local.kafka_topic}/${topic.name}"],
        [for topic in local.dead_letter_topics : "${local.kafka_topic}/${topic}"],
      )
    }
  }

  dynamic "statement" {
    for_each = length(var.consumed_topics) > 0 ? [1] : []
    content {
      sid       = "ReadConsumedTopics"
      actions   = ["kafka-cluster:DescribeTopic", "kafka-cluster:ReadData"]
      resources = [for topic in var.consumed_topics : "${local.kafka_topic}/${topic}"]
    }
  }

  dynamic "statement" {
    for_each = length(var.consumed_topics) > 0 ? [1] : []
    content {
      sid       = "OwnConsumerGroup"
      actions   = ["kafka-cluster:DescribeGroup", "kafka-cluster:AlterGroup"]
      resources = ["${local.kafka_group}/${var.service_name}"]
    }
  }
}

resource "aws_iam_role_policy" "kafka" {
  name   = "kafka-access"
  role   = aws_iam_role.pod.id
  policy = data.aws_iam_policy_document.kafka.json
}

resource "aws_eks_pod_identity_association" "this" {
  cluster_name    = var.platform.eks_cluster_name
  namespace       = var.kubernetes_namespace
  service_account = var.service_name
  role_arn        = aws_iam_role.pod.arn
  tags            = local.tags
}
