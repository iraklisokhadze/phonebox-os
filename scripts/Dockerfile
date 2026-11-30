# Build environment for PhoneBox OS (LineageOS 14.1 / Android 7.1). Android 7 needs OpenJDK 8, Python 2 and the
# older host tools of this era; Ubuntu 18.04 is the newest release that still has all of them.
#
#   docker build -t phonebox-os-builder scripts
#   docker run --rm -it -v "$PWD":/phonebox-os -v ~/phonebox-os-src:/src -v ~/.ccache:/ccache \
#       -e SRC_DIR=/src -e CCACHE_DIR=/ccache phonebox-os-builder /phonebox-os/scripts/build.sh grouper
FROM ubuntu:18.04

ENV DEBIAN_FRONTEND=noninteractive LC_ALL=C
RUN apt-get update && apt-get install -y --no-install-recommends \
        bc bison build-essential ca-certificates ccache curl flex g++-multilib gcc-multilib git git-lfs gnupg \
        gperf imagemagick lib32ncurses5-dev lib32readline-dev lib32z1-dev liblz4-tool libncurses5 \
        libncurses5-dev libsdl1.2-dev libssl-dev libxml2 libxml2-utils lzop openjdk-8-jdk pngcrush python \
        python3 rsync schedtool squashfs-tools unzip xsltproc zip zlib1g-dev \
    && rm -rf /var/lib/apt/lists/*

# Jack talks to its local server over TLS 1.0, which newer OpenJDK 8 updates disable ("Communication error with
# Jack server (35)"). Re-enable it for this local connection only.
RUN sed -i --follow-symlinks "/^jdk.tls.disabledAlgorithms=/ s/TLSv1, TLSv1.1, //" \
        /usr/lib/jvm/java-8-openjdk-amd64/jre/lib/security/java.security

RUN curl -fsSL https://storage.googleapis.com/git-repo-downloads/repo -o /usr/local/bin/repo \
    && chmod a+x /usr/local/bin/repo

# repo needs a git identity
RUN git config --system user.name "PhoneBox OS builder" \
    && git config --system user.email "builder@localhost" \
    && git config --system color.ui false

WORKDIR /src
