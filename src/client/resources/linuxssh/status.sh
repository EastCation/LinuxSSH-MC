export LC_ALL=C

# Print a file, escalating only when the current user is not allowed to read it.
# Uses tsu (Termux) directly, or passwordless sudo without prompting.
read_root() {
    if [ -r "$1" ]; then
        cat "$1"
    elif [ "$(id -u)" = "0" ]; then
        cat "$1"
    elif readlink -f "$(command -v sudo)" 2>/dev/null | grep -q 'tsu$'; then
        sudo cat "$1"
    elif sudo -n true >/dev/null 2>&1; then
        sudo -n cat "$1"
    else
        return 1
    fi
}

echo @@UPTIME
read_root /proc/uptime || uptime

echo @@LOAD
read_root /proc/loadavg

echo @@STAT
stat_line="$(read_root /proc/stat | awk '/^cpu /{print; exit}')"
if [ -n "$stat_line" ]; then
    printf '%s\n' "$stat_line"
else
    top -b -n 1 2>/dev/null | grep -m 1 -E 'cpu|Cpu'
fi

echo @@MEM
read_root /proc/meminfo | awk '/^(MemTotal|MemAvailable|MemFree|Buffers|Cached|SwapTotal|SwapFree):/{print}'

echo @@DISK
df -Pk 2>/dev/null | awk 'NR>1 && $1 ~ /^\/dev\// && $1 !~ /^\/dev\/loop/ && $6 !~ /^\/(apex|bootstrap-apex)(\/|$)/ {print $1, $2, $3}'

echo @@NET
read_root /proc/net/dev

echo @@PROC
( ps -eo pid,comm,pcpu,pmem --sort=-pcpu 2>/dev/null || ps -eo pid,comm,pcpu,pmem 2>/dev/null || ps -A -o pid,comm,pcpu,pmem 2>/dev/null || ps -eo pid,args 2>/dev/null ) | head -n 16

echo @@SYS
arch="$(uname -m 2>/dev/null)"
if [ "$arch" = "x86_64" ] || [ "$arch" = "i686" ] || [ "$arch" = "i386" ]; then
    chipset="$(lspci -mm 2>/dev/null | grep -i 'ISA bridge' | sed -n 's/.*"ISA bridge" "\([^"]*\)" "\([^"]*\)".*/\2/p' | head -n 1)"
else
    chipset=""
fi
vendor="$(cat /sys/devices/virtual/dmi/id/sys_vendor 2>/dev/null)"
product="$(cat /sys/devices/virtual/dmi/id/product_name 2>/dev/null)"
if [ -z "$product" ] && [ -r /proc/device-tree/model ]; then
    product="$(tr -d '\000' < /proc/device-tree/model 2>/dev/null)"
fi
host="$(printf '%s' "$vendor $product" | sed 's/^ *//;s/  */ /g;s/ *$//')"
if [ -z "$host" ] && command -v getprop >/dev/null 2>&1; then
    host="$(getprop ro.product.manufacturer 2>/dev/null) $(getprop ro.product.model 2>/dev/null)"
    host="$(printf '%s' "$host" | sed 's/^ *//;s/  */ /g;s/ *$//')"
fi
kernel="Linux-$(uname -r 2>/dev/null)"
cpu="$(awk -F: '/model name|^Processor|^Hardware/{gsub(/^ +/,"",$2); print $2; exit}' /proc/cpuinfo 2>/dev/null)"
if [ -z "$cpu" ]; then
    cpu="$arch"
fi
if [ "$cpu" = "$arch" ] && command -v getprop >/dev/null 2>&1; then
    soc="$(getprop ro.soc.model 2>/dev/null)"
    if [ -n "$soc" ]; then
        cpu="$soc"
    fi
fi
threads="$(grep -c '^processor' /proc/cpuinfo 2>/dev/null)"
cores="$(awk -F: '/^cpu cores/{gsub(/ /,"",$2); print $2; exit}' /proc/cpuinfo 2>/dev/null)"
if [ -z "$cores" ]; then
    cores="$threads"
fi
mhz="$(awk -F: '/cpu MHz/{gsub(/ /,"",$2); print $2; exit}' /proc/cpuinfo 2>/dev/null)"
if [ -z "$mhz" ] && [ -r /sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq ]; then
    khz="$(cat /sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq 2>/dev/null)"
    if [ -n "$khz" ]; then
        mhz="$((khz / 1000))"
    fi
fi
if [ -n "$(ls -A /sys/bus/usb/devices 2>/dev/null)" ]; then usb=1; else usb=0; fi
if ls /sys/class/net 2>/dev/null | grep -Eqi '^(wlan|wlp|wlx|wifi)'; then
    wlan=1
elif read_root /proc/net/dev 2>/dev/null | grep -Eqi '^[[:space:]]*(wlan|wlp|wlx|wifi)'; then
    wlan=1
else
    wlan=0
fi
if ls /dev/sr* >/dev/null 2>&1; then dvd=1; else dvd=0; fi
if ls /dev/video* >/dev/null 2>&1; then cam=1; else cam=0; fi
printf 'host=%s\n' "$host"
printf 'kernel=%s\n' "$kernel"
printf 'arch=%s\n' "$arch"
printf 'cpu=%s\n' "$cpu"
printf 'cores=%s\n' "$cores"
printf 'threads=%s\n' "$threads"
printf 'mhz=%s\n' "$mhz"
printf 'chipset=%s\n' "$chipset"
printf 'usb=%s\n' "$usb"
printf 'wlan=%s\n' "$wlan"
printf 'dvd=%s\n' "$dvd"
printf 'cam=%s\n' "$cam"

echo @@END
