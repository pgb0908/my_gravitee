# Fresh-clone APIM build prompt

Give this entire document to your coding AI after cloning `gravitee-io/gravitee-api-management`. It is self-contained: no previous conversation, setup ZIP, repository scripts or manually installed Gravitee artifacts are required.

Reference verification: macOS on Apple Silicon, OpenJDK 21.0.2 / 25.0.2, Maven 3.9.11, Node.js 24.22.1 and Yarn 4.1.1. A fresh checkout and empty Maven repository completed the 142-module build and 22 gRPC tests with Nx build-result reuse disabled. Other operating systems and an empty global Yarn download cache were not verified. Repeat the checks on the target machine.

## Task and boundaries

Build the **entire default root Maven reactor**, not only `gravitee-apim-gateway`. Work through the checklist and report actual evidence. Follow the repository's `AGENTS.md` instructions. Preserve unrelated work, do not commit/push, and never reveal credentials.

This procedure targets commit `1fb71bd668b49379e5d577aeb1cb6713db9d0ab4` (APIM 4.14.0-SNAPSHOT). If the checkout differs, inspect its POM versions before proceeding: the pinned dependency list is not a guarantee for another revision. Never reset an existing checkout silently. A freshly cloned, otherwise untouched checkout may be switched to this validated commit for reproducibility when that matches the user's task.

Scope: Gateway, Management API, shared Java modules and Gamma, including UI bundles invoked by Maven. Independent Console/Portal application builds, Docker images, distribution assembly and the full test suite are separate tasks. A successful build is not proof that the complete application stack has started.

## 1. Inspect and prepare the environment

- [ ] Find the root with `git rev-parse --show-toplevel`; inspect `git status --short` and `git rev-parse HEAD`.
- [ ] Inspect existing installations before downloading anything. Required: Git, Bash (3.2 or later), Maven 3.9.11, JDK 25, JDK 21, Node.js 24 and Yarn 4.1.1. Python 3 is useful for inspecting/editing POMs but is not required by the build block below.
- [ ] Set `JAVA_HOME` to JDK 25 and `JAVA21_HOME` to JDK 21. Both need `bin/java` and `bin/javac`. Prefer existing IntelliJ-downloaded JDKs; do not copy someone else's home path. On macOS, inspect `$HOME/Library/Java/JavaVirtualMachines`; JDK homes normally end in `Contents/Home`.
- [ ] Verify both Java versions, `mvn --version`, `node --version` and `yarn --version`. Maven must use JDK 25 for APIM. Older upstream annotation processors require JDK 21; Exchange's newer build plugins require JDK 25.
- [ ] If a prerequisite is missing, install it from its official source using the environment's permission mechanism, prefer a user-local installation, and record what was added. Do not silently change system security or shell startup files. Do not install Rosetta for this procedure.
- [ ] Verify access to GitHub, Maven Central and Yarn's public package registry. Inspect whether Maven settings or mirrors affect resolution without printing secrets. No private Gravitee Maven credentials are assumed.
- [ ] Explain downloads and storage: pinned upstream source clones in a temporary directory; Maven artifacts, plugin tool runtimes and root `target/` output; JavaScript dependencies and caches for Gamma UI builds. Source clones are automatically removed. Do not delete caches or outputs needed by the user's IDE.

## 2. Apply only the required checkout changes

The original checkout selects gRPC generator 1.65.0, whose macOS ARM-labelled executable is Intel-only. Use the native-capable generator and align its runtime so generated code compiles. These are **security-sensitive dependency changes**. Do not change unrelated runtime versions.

- [ ] In the root `pom.xml`, change `<grpc-java.version>1.65.0</grpc-java.version>` to `<grpc-java.version>1.76.0</grpc-java.version>`. If already 1.76.0, leave it. If another value is present, inspect the revision rather than blindly replacing it.
- [ ] In `gravitee-apim-bom/pom.xml`, add this as the **first** dependency under `dependencyManagement/dependencies`, ahead of the other imported BOMs. Do not duplicate it if an equivalent import already exists:

```xml
<dependency>
    <groupId>io.grpc</groupId>
    <artifactId>grpc-bom</artifactId>
    <version>${grpc-java.version}</version>
    <type>pom</type>
    <scope>import</scope>
</dependency>
```

- [ ] Review the diff. Retain the existing formatting and all validation. Do not edit generated Java or Automation API/CRD source to get past a build failure.

## 3. Prepare public dependencies and build

The pinned releases below are missing from Maven Central in this revision. Build their official public sources instead of copying another person's Maven cache. Several versions of the same library are needed to compile older upstream releases; APIM still selects its own BOM versions.

- [ ] Export the actual JDK homes and select the Maven repository configured in the user's IDE. For a normal developer setup, use the persistent default `~/.m2/repository` (leave `MAVEN_REPO_LOCAL` unset), unless the IDE explicitly uses another path. Keep the installed artifacts. An empty temporary repository is an optional, separate reproducibility check; success there does not complete the user's workstation setup.
- [ ] Run the following Bash block from the checkout, capture its complete log and preserve its exit status. It can be executed as a temporary script; do not require a script to have been committed to the clone. Do not run competing builds in the same checkout. Initial downloads and compilation can take several minutes.
- [ ] Monitor each `Preparing ...` stage and the Maven reactor summary. If using `tee`, enable `pipefail`. Stop on failure and diagnose the first causal error. Do not skip validation, silently change versions, copy local JARs, or claim success from an intermediate `BUILD SUCCESS`.

```bash
set -euo pipefail

root=$(git rev-parse --show-toplevel)
[[ -f "$root/gravitee-apim-bom/pom.xml" ]] || { echo 'Run inside the APIM monorepo.' >&2; exit 1; }

require_jdk() {
    local home=$1 version=$2
    if [[ -z "$home" || ! -x "$home/bin/java" || ! -x "$home/bin/javac" ]] || ! "$home/bin/java" -version 2>&1 | grep -Eq "version \"${version}([.\"]|$)"; then
        printf 'JDK %s is required; set %s to its installation directory.\n' "$version" "$3" >&2
        exit 1
    fi
}
require_jdk "${JAVA_HOME:-}" 25 JAVA_HOME
require_jdk "${JAVA21_HOME:-}" 21 JAVA21_HOME
for tool in git mvn node yarn; do
    command -v "$tool" >/dev/null || { printf 'Required tool missing: %s\n' "$tool" >&2; exit 1; }
done
[[ $(node --version) == v24.* ]] || { echo 'Node.js 24 is required for the root reactor UI builds.' >&2; exit 1; }
[[ $(yarn --version) == 4.1.1 ]] || { echo 'Yarn 4.1.1 is required by the root workspace.' >&2; exit 1; }
maven=$(command -v mvn)
repo=${MAVEN_REPO_LOCAL:-"$HOME/.m2/repository"}
mkdir -p "$repo"
repo=$(cd "$repo" && pwd)
work=$(mktemp -d "${TMPDIR:-/tmp}/gateway-sources.XXXXXX")
trap 'rm -rf -- "$work"' EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
export TZ=UTC

while read -r name version commit modules jdk; do
    [[ -z "$name" || "$name" == \#* ]] && continue
    printf '\nPreparing %s %s (%s)\n' "$name" "$version" "$commit"
    source_dir="$work/$name-$version"
    git init -q "$source_dir"
    git -C "$source_dir" fetch -q --depth 1 "https://github.com/gravitee-io/$name.git" "$commit"
    git -C "$source_dir" checkout -q --detach FETCH_HEAD
    [[ $(git -C "$source_dir" rev-parse HEAD) == "$commit" ]] || { echo 'Source revision mismatch' >&2; exit 1; }
    selection=(-DskipTests)
    if [[ "$modules" == '-N' ]]; then
        selection+=(-N)
    elif [[ "$modules" != '-' ]]; then
        selection+=(-pl "$modules" -am)
    fi
    # Older releases use JDK 21 annotation processors; newer parents require JDK 25.
    case "${jdk:-21}" in
        21) build_jdk=$JAVA21_HOME ;;
        25) build_jdk=$JAVA_HOME ;;
        *) echo "Unsupported source JDK: $jdk" >&2; exit 1 ;;
    esac
    (cd "$source_dir" && JAVA_HOME="$build_jdk" PATH="$build_jdk/bin:$PATH" \
        "$maven" -B -ntp "-Dmaven.repo.local=$repo" "${selection[@]}" clean install)
done <<'APIM_SOURCES'
# repository version commit modules (- means all; -N means POM only) optional-jdk (default 21)
gravitee-bom 9.0.11 ac056c1ef4ff2ea698939f573f8503d0d37a2101 -N
gravitee-bom 9.0.9 7d7337af4b4cbdb64fc1804ee821ab406d368765 -N
gravitee-common 5.2.2 465d928fcd1c238289d4b26cc9de36d2488aff38 -
gravitee-agent-provider-api 1.0.0-alpha.4 b0d0f93e194d96d2f578d1c2d4a4c10eef6f24e2 -
gravitee-agent-provider-api 1.0.0-alpha.6 f69521ec3f95bef77865bbc68079f911e2916e5b -
gravitee-plugin 5.2.0-alpha.1 5a4f2041bf618176389845ba4cb62c17e1ac11a0 -
gravitee-node 9.14.0 a712eaf808de89d0738b2600ac2a551822f4768c gravitee-node-logging
gravitee-kubernetes 4.0.1 67fea54edfb04ea5219e27c65572226081da21c2 -
gravitee-gateway-api 7.2.0-alpha.3 d818e4710e74e3b7eb7ba571ffabf9bfd0efb3b6 -
gravitee-reporter-api 3.4.0 e4fa744152019922aa6a443f8ff81975dd902fb2 -
gravitee-expression-language 5.0.1 9abb98249ee492ffaa1fc8607f32218fe25e2438 -
gravitee-alert-api 4.0.0 beff5e486cb10b9326aef7ecbadd029e4a0e0c8f -
gravitee-node 9.17.0 23a8b5f2ba02966a80e0a67cddf7bbac9359f128 gravitee-node-container,gravitee-node-cache/gravitee-node-cache-plugin-standalone,gravitee-node-services/gravitee-node-services-upgrader,gravitee-node-services/gravitee-node-services-initializer
gravitee-resource-schema-registry-provider-api 1.2.0 c28921e1c92d36984c2e611c558524698a0c3107 -
gravitee-connector-http 6.0.5 7602ff5034206aec1c7b96522530d6d4855d3c3a -
gravitee-reporter-api 2.8.1 4e2a91ab2bedefbc079be1e578a56fd40d33f54a -
gravitee-common-elasticsearch 7.4.0 124b744540a6c6956cdb4284e819f5c486850185 -
gravitee-json-validation 3.0.5 02620b06f331a603928a77e33437baee783e91aa -
gravitee-exchange 3.1.0 9fd7bcdaf26c4593e454dda469de99a093812397 - 25
gravitee-node 9.16.2 ffafaf1d262ad84f88b17796111b1b4d024635af gravitee-node-api
gravitee-cockpit-api 4.1.0 7dbe3f02b2982c93227be8004dce0f8ca2a40a2b -
APIM_SOURCES

export PATH="$JAVA_HOME/bin:$PATH"
cd "$root"
"$maven" -B -ntp "-Dmaven.repo.local=$repo" clean install -DskipTests
"$maven" -B -ntp "-Dmaven.repo.local=$repo" -pl gravitee-apim-gateway/gravitee-apim-gateway-tests-sdk '-Dtest=GatewayTestingExtensionTest#should_success_grpc_test' test
"$maven" -B -ntp "-Dmaven.repo.local=$repo" -pl gravitee-apim-gateway/gravitee-apim-gateway-integration-tests '-Dtest=Grpc*IntegrationTest' test
```

The installation phases intentionally use `-DskipTests`: they compile test sources but do not run every upstream or APIM test. The final two commands execute real gRPC tests. Do not describe this as a full test-suite pass. Docker is not needed for these targeted smoke tests; broader repository tests may require it.

## 4. Verify and hand off

- [ ] Confirm the complete sequence exits with status 0. Expect the default root reactor to contain 142 modules at the specified commit; check that Management API and Gamma are included and no module failed.
- [ ] Confirm the SDK smoke test runs 1 test and the gRPC integration selection runs 21 tests, with zero failures/errors/skips at this revision. Inspect `target/surefire-reports/TEST-*.xml` or the actual Maven summaries. Zero failures without executed tests is not a pass.
- [ ] Confirm temporary source directories created by this run were cleaned up. Delete only known temporary files you created; do not remove arbitrary `/tmp` paths or the user's existing caches.
- [ ] Inspect `git diff --check` and `git status --short`. Apart from pre-existing changes, only the two intentional POM edits should remain; no persistent bootstrap scripts, clone directories or generated-source edits are needed in Git.
- [ ] If you also verified with an isolated Maven repository, populate the IDE's persistent repository and verify dependency resolution there before deleting the isolated one. Do not report the workstation ready based only on a temporary-cache build. Leave required artifacts and generated sources in place, and have IntelliJ reload the root Maven project. Plain `mvn` does not automatically read the `MAVEN_REPO_LOCAL` environment variable; this build block passes the property explicitly.
- [ ] For later ordinary builds, run `mvn clean install -DskipTests` from the root, adding `-Dmaven.repo.local=/actual/repository/path` when using the isolated repository. Do not rebuild every upstream library for each source edit.
- [ ] Report OS/architecture, tool versions, actual commands, repository path, reactor/test results, the two POM changes, installed tools and retained caches. Distinguish public dependency preparation, compilation, targeted tests, frontend-cache usage and runtime startup. Do not claim another OS or a cold JavaScript cache was verified without testing it.
- [ ] If a distribution is requested later, read the repository's separate distribution-reactor instructions and pass the matching `apim.core.version`; the root reactor does not assemble it.
