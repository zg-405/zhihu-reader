#!/usr/bin/env bash
# 离线构建（原生 Swing 版）：直接用本机 IDEA 的类库编译，不联网、不需要 Gradle。
# 源码只用 2019 起就稳定的平台 API + JDK 自带 HTTP/JSON 能力，
# 不引用 JCEF、不依赖任何第三方库；产物是 Java 8 字节码（major 52）。
#
#   ./build-offline.sh
#   IDEA_HOME=/path/to/idea/Contents ./build-offline.sh   # 自定义 IDE 路径（macOS/Linux）
set -euo pipefail
cd "$(dirname "$0")"

VERSION="1.0.1"
ARTIFACT="zhihu-reader-1.0.1.zip"
LIBDIR="zhihu-reader"

IDEA_HOME="${IDEA_HOME:-}"
if [[ -z "$IDEA_HOME" ]]; then
  for c in \
    "/Applications/IntelliJ IDEA.app/Contents" \
    "/Applications/IntelliJ IDEA Community.app/Contents" \
    "$HOME/Applications/IntelliJ IDEA.app/Contents" \
    "/opt/idea" "/opt/idea/Contents" "/usr/local/idea"; do
    if [[ -d "$c/lib" ]]; then IDEA_HOME="$c"; break; fi
  done
fi
if [[ -z "$IDEA_HOME" || ! -d "$IDEA_HOME/lib" ]]; then
  echo "找不到 IDEA 安装目录。请设置 IDEA_HOME 指向包含 lib/ 的目录。" >&2
  exit 1
fi

# 优先用 IDE 自带 JBR 的 javac：新版 IDEA 的类是 class 69，需要对应 JDK 才能读
JAVAC=""
for c in "$IDEA_HOME/jbr/Contents/Home/bin/javac" "$IDEA_HOME/jbr/bin/javac"; do
  [[ -x "$c" ]] && JAVAC="$c" && break
done
if [[ -z "$JAVAC" ]]; then JAVAC="$(command -v javac || true)"; fi
if [[ -z "$JAVAC" ]]; then echo "找不到 javac" >&2; exit 1; fi

JAR="$(dirname "$JAVAC")/jar"
if [[ ! -x "$JAR" ]]; then JAR="$(command -v jar || true)"; fi
if [[ -z "$JAR" ]]; then echo "找不到 jar" >&2; exit 1; fi

CP="$(find "$IDEA_HOME" -name '*.jar' -print | tr '\n' ':')"
echo "IDE:    $IDEA_HOME"
echo "javac:  $JAVAC"

rm -rf build/classes build/jar-stage build/dist-stage
mkdir -p build/classes build/jar-stage "build/dist-stage/$LIBDIR/lib"

# shellcheck disable=SC2046
"$JAVAC" --release 8 -proc:none -implicit:none -Xlint:-options -encoding UTF-8 \
  -cp "$CP" -d build/classes $(find src/main/java -name '*.java')
echo "编译通过（Java 8 字节码）"

cp -R build/classes/. build/jar-stage/
cp -R src/main/resources/META-INF src/main/resources/icons build/jar-stage/
# IDEA 的 jar 里带少量注解源码，javac 可能隐式编译出 org/jetbrains/... 类；
# 这些类 IDE 运行时本来就提供，不该打进插件包。本插件自身类全在 com/moyu 下。
rm -rf build/jar-stage/org
"$JAR" cf "build/dist-stage/$LIBDIR/lib/$LIBDIR-$VERSION.jar" -C build/jar-stage .

rm -f "$ARTIFACT"
if command -v zip >/dev/null 2>&1; then
  # 产物统一放在工作区根目录（../），与历史交付位置一致，避免源码目录里
  # 又堆出一份同名 zip、装的时候拿到旧包
  (cd build/dist-stage && zip -qr "../../$ARTIFACT" "$LIBDIR")
  mv -f "$ARTIFACT" ../
else
  "$JAR" cf "$ARTIFACT" -C build/dist-stage "$LIBDIR"
  mv -f "$ARTIFACT" ../
fi
echo "已生成: $ARTIFACT"
