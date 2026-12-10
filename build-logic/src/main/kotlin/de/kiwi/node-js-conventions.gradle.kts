package de.kiwi

plugins {
    id("com.github.node-gradle.node")
}

node {
    download = true
    version = "24.22.1"
    // Install the exact dependency versions of package-lock.json, failing if it doesn't match package.json
    npmInstallCommand = "ci"
}
