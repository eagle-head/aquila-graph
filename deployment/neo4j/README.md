# Local Neo4j

Aquila Graph runs as a local Java 25 process. Neo4j Community Edition runs in
Docker and retains its database in the `aquila-graph-neo4j-data` named volume.
The pinned `neo4j:2026.08.1` image exposes Browser only on local port `7474` and
Bolt only on local port `7687`.

The service is configured with an 8 GiB container memory limit with no additional swap and a
two-CPU quota. Neo4j starts with a 512 MiB heap, can grow its heap to 5 GiB, and
has separate 512 MiB page-cache and direct-buffer budgets. The container JVM trims
unused native heap every 10 seconds. Transaction memory is capped at 4 GiB.
Transaction logs rotate at 32 MiB with two retained files
subject to checkpoint requirements; Docker logs rotate at 10 MiB with two files.
The [Compose configuration](compose.yaml) owns these development settings. The
[test database runbook](testing.md) describes the separately owned disposable
integration instances.

## Supported verification scope

Neo4j Community Edition is the required database verification baseline for this
open-source project. The maintainer confirmed that paid-edition verification is
outside the project scope on October 1, 2026. A selective role-based account that
can create constraints while being denied constraint inspection is not applicable
to this baseline: Community has no roles and its users have implied administrator
privileges. That authorization-specific observation remains unexecuted; it is not
a passing test or a claim of Enterprise compatibility. [Neo4j user administration](https://neo4j.com/docs/operations-manual/current/authentication-authorization/manage-users/)
documents the edition distinction.

Constraint creation, `SHOW CONSTRAINTS`, and exact required-definition validation
remain part of the publication contract. Both identity constraints must be
verified before any analysis projection is written. Metadata query failures,
missing or incompatible definitions, and schema-session close failures still
prevent publication. `CREATE CONSTRAINT ... IF NOT EXISTS` alone cannot establish
the required definitions when an existing constraint blocks creation.
[Constraint creation](https://neo4j.com/docs/cypher-manual/current/schema/constraints/create-constraints/)
and [constraint inspection](https://neo4j.com/docs/cypher-manual/current/schema/constraints/list-constraints/)
describe those commands; the [adapter](../../src/main/java/org/aquilagraph/repository/neo4j/Neo4jAnalysisRunRepository.java:100)
and [definition validator](../../src/main/java/org/aquilagraph/repository/neo4j/Neo4jSchema.java:36)
own the executable checks.

All configured unit, static-analysis, packaged-process, and Community integration
gates remain required. The [build quality guide](../../docs/build-quality.md)
defines those gates; the [publication contract](../../docs/design/analysis-repository.md#stored-projection-and-verification-scope)
records the supported verification boundary.

## Credentials

Copy `.env.example` to `.env`, choose a local password, and keep `.env`
untracked. Compose interpolates that value into `NEO4J_AUTH`; the same value
must be available to the CLI as `NEO4J_PASSWORD` or
`AQUILA_GRAPH_NEO4J_PASSWORD`.

Database integration tests use their own disposable managed instance and generated credentials. The [test database runbook](testing.md) owns that lifecycle and its resource limits; this Compose service is the persistent local development database.

## Operations

Run these commands from the repository root:

```powershell
docker compose -f deployment\neo4j\compose.yaml up -d
docker compose -f deployment\neo4j\compose.yaml ps
docker compose -f deployment\neo4j\compose.yaml logs neo4j
```

The Compose health check calls `cypher-shell` over Bolt and executes `RETURN 1`;
container startup alone is not treated as database readiness.

Once Neo4j is healthy, use the [packaged CLI](../../README.md#build-and-run)
to analyze the port parser and persist its completed run. Set the password in
the same PowerShell session.

```powershell
$env:NEO4J_PASSWORD = '<the value from deployment\neo4j\.env>'
.\target\aquila-graph\aquila-graph.cmd src/test/resources/method-flow/parsing --release 25 --persist
```

Stop Neo4j without removing its data:

```powershell
docker compose -f deployment\neo4j\compose.yaml down
```

## Deliberate data removal

The following is destructive and is never part of normal shutdown. Run it only
when all data in the local Neo4j volume may be permanently discarded:

```powershell
docker compose -f deployment\neo4j\compose.yaml down
docker volume rm aquila-graph-neo4j-data
```

## References

- [Docker memory constraints](https://docs.docker.com/engine/containers/resource_constraints/)
- [Neo4j memory configuration](https://neo4j.com/docs/operations-manual/current/performance/memory-configuration/)
- [JVM direct-buffer limit](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java)
- Neo4j Operations Manual, [Run Neo4j in a Docker container](https://neo4j.com/docs/operations-manual/current/docker/)
- Neo4j Operations Manual, [Deploy a Neo4j standalone server with Docker Compose](https://neo4j.com/docs/operations-manual/current/docker/docker-compose-standalone/)
- Neo4j Operations Manual, [Persisting data with Docker volumes](https://neo4j.com/docs/operations-manual/current/docker/mounting-volumes/)
