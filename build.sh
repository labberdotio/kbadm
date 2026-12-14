#!/usr/bin/env bash
set -ex

LOCAL_REGISTRY="${LOCAL_REGISTRY:-buildregistry.localdomain}"
# Dockerfile: copies a war built locally (below).
# Dockerfile.multistage: runs the Maven build inside the container,
# so the local build step is skipped for it.
DOCKERFILE="${DOCKERFILE:-Dockerfile}"

# Docker tags only allow [a-zA-Z0-9._-]; replace anything else with '-'
GIT_BRNCH=$(git rev-parse --abbrev-ref HEAD | sed 's/[^A-Za-z0-9._-]/-/g')
GIT_SHA=$(git rev-parse HEAD | cut -c 1-8)

if [ "$DOCKERFILE" != "Dockerfile.multistage" ]; then
	# There is no aggregator pom: kbadmlib must be installed to the
	# local repository first, then kbadmapp packages the executable
	# war. The lib's tests are integration tests against live
	# infrastructure and are skipped (maven.test.skip also skips
	# compiling them).
	(cd kbadmlib && mvn clean install -Dmaven.test.skip=true)
	(cd kbadmapp && mvn clean package -Dmaven.test.skip=true)
	# .dockerignore excludes target/ from the build context, so the
	# war is staged to dist/ (gitignored) for the COPY.
	mkdir -p dist
	cp kbadmapp/target/kbadmapp-1.0-SNAPSHOT.war dist/kbadmapp.war
fi

IMAGE="${LOCAL_REGISTRY}/kbadm:${GIT_BRNCH}-${GIT_SHA}"
LATEST_IMAGE="${LOCAL_REGISTRY}/kbadm:latest"
podman build \
    --build-arg WAR_FILE=dist/kbadmapp.war \
    -t $IMAGE -f $DOCKERFILE .

podman push --tls-verify=false $IMAGE
podman tag $IMAGE $LATEST_IMAGE
podman push --tls-verify=false $LATEST_IMAGE
