#!/bin/bash
set -e
export LD_LIBRARY_PATH=/home/administrator/sqlcipher_libs
export JAVA_LIBRARY_PATH=/home/administrator/sqlcipher_libs
cd /tmp/sqlcipher_test
java -cp . SqlCipherNativeLibTest
