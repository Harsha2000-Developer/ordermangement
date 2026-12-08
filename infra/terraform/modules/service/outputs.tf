output "database_jdbc_url" {
  description = "JDBC URL for the Helm value config.DATABASE_URL."
  value       = "jdbc:postgresql://${aws_db_instance.this.endpoint}/${local.db_name}?sslmode=require"
}

output "database_secret_arn" {
  description = "Secrets Manager secret holding the database username and password (Helm value externalSecret.remoteKey)."
  value       = aws_db_instance.this.master_user_secret[0].secret_arn
}

output "pod_role_arn" {
  description = "IAM role assumed by the service's pods."
  value       = aws_iam_role.pod.arn
}

output "topics" {
  description = "Kafka topics created by this stack."
  value       = concat(keys(kafka_topic.produced), keys(kafka_topic.dead_letter))
}
