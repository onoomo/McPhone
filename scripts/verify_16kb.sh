#!/usr/bin/env bash
# 校验 APK 是否满足 Google Play 16KB 页面大小要求：
# 1) .so 未压缩且按 16KB zip 对齐 (zipalign -c -P 16)
# 2) ELF LOAD 段对齐 >= 2**14 (16384)
# 3) GNU_RELRO 合规（结束地址 16KB 对齐，或同 LOAD 段后无可写数据）
set -euo pipefail

APK="${1:-}"
if [[ -z "$APK" || ! -f "$APK" ]]; then
  echo "用法: $0 <app-debug.apk>" >&2
  exit 1
fi

SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [[ -z "$SDK_ROOT" ]]; then
  echo "请设置 ANDROID_HOME 或 ANDROID_SDK_ROOT" >&2
  exit 1
fi

ZIPALIGN="$(ls -1 "$SDK_ROOT"/build-tools/*/zipalign | sort -V | tail -1)"
OBJDUMP="$(ls -1 "$SDK_ROOT"/ndk/*/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-objdump | sort -V | tail -1)"
READELF="$(ls -1 "$SDK_ROOT"/ndk/*/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf | sort -V | tail -1)"

hex_to_dec() { echo $((16#${1#0x})); }

echo "==> APK: $APK"
echo "==> zipalign: $ZIPALIGN"
"$ZIPALIGN" -c -P 16 -v 4 "$APK" | tail -5

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
unzip -q -o "$APK" 'lib/*/*.so' -d "$TMP"

shopt -s nullglob
SOS=("$TMP"/lib/*/*.so)
if [[ ${#SOS[@]} -eq 0 ]]; then
  echo "错误：APK 中未找到任何原生库" >&2
  exit 1
fi

FAIL=0
for SO in "${SOS[@]}"; do
  echo "==> 检查 ${SO#$TMP/}"
  "$OBJDUMP" -p "$SO" | grep 'LOAD' || true

  BAD_LOAD=0
  while read -r align; do
    if (( align < 14 )); then BAD_LOAD=1; fi
  done < <("$OBJDUMP" -p "$SO" | grep 'LOAD' | sed -E 's/.*align 2\*\*([0-9]+).*/\1/')
  if (( BAD_LOAD == 1 )); then
    echo "  [FAIL] 存在 < 2**14 的 LOAD 段"
    FAIL=1
  else
    echo "  [OK] LOAD 段对齐 >= 2**14"
  fi

    RELRO_LINE="$("$READELF" -Wl "$SO" | grep 'GNU_RELRO' | head -1 || true)"
    if [[ -n "$RELRO_LINE" ]]; then
      read -r -a cols <<< "$RELRO_LINE"
      RELRO_VADDR=$(hex_to_dec "${cols[2]}")
      RELRO_END=$(( RELRO_VADDR + $(hex_to_dec "${cols[5]}") ))
      # 找出包含 RELRO 的 LOAD 段，检查 RELRO 之后该段内是否还有可写数据
      RELRO_LOAD_END=0
      while read -r line; do
        read -r -a lc <<< "$line"
        start=$(hex_to_dec "${lc[2]}")
        end=$(( start + $(hex_to_dec "${lc[5]}") ))
        if (( start <= RELRO_VADDR && end >= RELRO_END )); then
          RELRO_LOAD_END=$end
        fi
      done < <("$READELF" -Wl "$SO" | grep 'LOAD')

      RELRO_PAGE_END=$(( ((RELRO_END + 0x3fff) / 0x4000) * 0x4000 ))
      # 合规条件：RELRO 结束 16KB 对齐，或所在 LOAD 段在 RELRO 处结束，
      # 且下一个可写 LOAD 段不落在 RELRO 所在的 16KB 页内
      NEXT_LOAD_OVERLAP=0
      while read -r line; do
        read -r -a lc <<< "$line"
        start=$(hex_to_dec "${lc[2]}")
        if (( start > RELRO_END && start < RELRO_PAGE_END )); then
          NEXT_LOAD_OVERLAP=1
        fi
      done < <("$READELF" -Wl "$SO" | grep 'LOAD')

      if (( RELRO_END % 0x4000 != 0 && RELRO_LOAD_END != RELRO_END )) || (( NEXT_LOAD_OVERLAP == 1 )); then
        echo "  [FAIL] GNU_RELRO 结束未按 16KB 对齐且同页/同 LOAD 段内有可写数据"
        FAIL=1
      else
        echo "  [OK] GNU_RELRO 合规"
      fi
    else
      echo "  [OK] 无 GNU_RELRO 段"
    fi
done

if (( FAIL == 1 )); then
  echo "16KB 校验未通过" >&2
  exit 1
fi
echo "16KB 校验通过：所有 .so 均符合 16KB 对齐与 RELRO 要求"
