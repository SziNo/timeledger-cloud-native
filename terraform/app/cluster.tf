# ==========================================================================================
# What this root reads from the platform: looked up in AWS by the cluster's NAME, not from the
# infra root's state (terraform_remote_state). The state would give every infra output, and
# reading it needs access to the whole state file; a data source needs only eks:DescribeCluster.
# The cluster must exist: until then this root can be validated, not planned.
# ==========================================================================================
data "aws_eks_cluster" "this" {
  name = var.cluster_name # from terraform.tfvars: the same as in terraform/platform
}

locals {
  vpc_id = data.aws_eks_cluster.this.vpc_config[0].vpc_id # the VPC of the cluster: RDS and the VPC origin go here

  # The cluster was created in the PRIVATE subnets only: the database goes there too, out of reach from the internet.
  private_subnet_ids = data.aws_eks_cluster.this.vpc_config[0].subnet_ids

  # Every node has this security group (system nodes and Karpenter nodes). Pods use their node's
  # security group, so the database allows PostgreSQL's port 5432 from this group only (database.tf).
  cluster_security_group_id = data.aws_eks_cluster.this.vpc_config[0].cluster_security_group_id
}

# The VPC itself: its address range is the API's TIMELEDGER_TRUSTED_PROXIES (secrets.tf).
data "aws_vpc" "this" {
  id = local.vpc_id
}
