#!/bin/bash
input=$(cat)

MODEL=$(echo "$input" | jq -r '.model.display_name')
DIR=$(echo "$input" | jq -r '.workspace.current_dir')
COST=$(echo "$input" | jq -r '.cost.total_cost_usd // 0')
IN_TOK=$(echo "$input" | jq -r '.context_window.total_input_tokens // 0')
OUT_TOK=$(echo "$input" | jq -r '.context_window.total_output_tokens // 0')
CTX_MAX=$(echo "$input" | jq -r '.context_window.context_window_size // 0')
PCT=$(( CTX_MAX > 0 ? IN_TOK * 100 / CTX_MAX : 0 ))
FAST=$(echo "$input" | jq -r '.fast_mode // false')
DURATION_MS=$(echo "$input" | jq -r '.cost.total_duration_ms // 0')
FIVE_H=$(echo "$input" | jq -r '.rate_limits.five_hour.used_percentage // empty')
FIVE_H_RESET=$(echo "$input" | jq -r '.rate_limits.five_hour.resets_at // empty')
WEEK=$(echo "$input" | jq -r '.rate_limits.seven_day.used_percentage // empty')
WEEK_RESET=$(echo "$input" | jq -r '.rate_limits.seven_day.resets_at // empty')

CYAN='\033[36m'; GREEN='\033[32m'; YELLOW='\033[33m'; RED='\033[31m'; RESET='\033[0m'
PURPLE='\033[35m'; DIM='\033[2m'; BOLD='\033[1m'; BLINK='\033[5m'

# Absolute token budget, model-independent (opus[1m] would hide 150k as "15%")
WARN_TOK=${CLAUDE_CTX_WARN_TOKENS:-150000}

color_for_pct() {
  local v=$1
  if (( v < 60 )); then
    printf '%s' "$GREEN"
  elif (( v <= 85 )); then
    printf '%s' "$YELLOW"
  else
    printf '%s' "$RED"
  fi
}

# Power icon reflects the most-consumed limit window, colored by thirds
power_icon_for() {
  local v=$1
  if (( v < 33 )); then printf '🟢'
  elif (( v < 66 )); then printf '🟡'
  else printf '🔴'; fi
}

# Human-friendly countdown until a unix reset timestamp
fmt_reset() {
  local resets_at=$1 now delta d h m
  [ -z "$resets_at" ] && { printf '?'; return; }
  now=$(date +%s)
  delta=$(( resets_at - now ))
  (( delta <= 0 )) && { printf 'now'; return; }
  d=$(( delta / 86400 )); h=$(( (delta % 86400) / 3600 )); m=$(( (delta % 3600) / 60 ))
  if (( d > 0 )); then printf '%dd %dh' "$d" "$h"
  elif (( h > 0 )); then printf '%dh %dm' "$h" "$m"
  else printf '%dm' "$m"; fi
}

# Absolute clock time of a reset: 1752000000 -> ↺18:00
fmt_clock() {
  local resets_at=$1
  [ -z "$resets_at" ] && return
  printf '↺%s' "$(date -r "$resets_at" +%H:%M 2>/dev/null)"
}

# Compact token count: 12345 -> 12.3k, 1234567 -> 1.2M
fmt_tok() {
  local n=$1
  if (( n >= 1000000 )); then printf '%d.%dM' $(( n / 1000000 )) $(( (n % 1000000) / 100000 ))
  elif (( n >= 1000 )); then printf '%d.%dk' $(( n / 1000 )) $(( (n % 1000) / 100 ))
  else printf '%d' "$n"; fi
}

# One rate-limit segment: label used% + remaining + reset countdown
limit_seg() {
  local label=$1 used_raw=$2 reset_at=$3 used color left
  [ -z "$used_raw" ] && return
  used=$(printf '%.0f' "$used_raw")
  left=$(( 100 - used ))
  color=$(color_for_pct "$used")
  printf '%s %s%s %d%%%s %s(left %d%% · %s %s)%s' \
    "$(power_icon_for "$used")" "$color" "$label" "$used" "$RESET" "$DIM" "$left" "$(fmt_reset "$reset_at")" "$(fmt_clock "$reset_at")" "$RESET"
}

# Bar tracks the absolute budget, not the model window
WPCT=$(( IN_TOK * 100 / (WARN_TOK > 0 ? WARN_TOK : 150000) ))
ALERT=""
if (( WPCT >= 100 )); then
  BAR_COLOR="${BLINK}${RED}"; ALERT="${BLINK}${RED}🟥${RESET} "
elif (( WPCT >= 80 )); then BAR_COLOR="$YELLOW"
else BAR_COLOR="$GREEN"; fi

FILLED=$((WPCT / 10)); (( FILLED > 10 )) && FILLED=10
EMPTY=$((10 - FILLED))
printf -v FILL "%${FILLED}s"; printf -v PAD "%${EMPTY}s"
BAR="${FILL// /█}${PAD// /░}"

MINS=$((DURATION_MS / 60000))

BRANCH=""
git rev-parse --git-dir > /dev/null 2>&1 && BRANCH=" | 🌿 ${PURPLE}$(git branch --show-current 2>/dev/null)${RESET}"

FAST_TAG=""
[ "$FAST" = "true" ] && FAST_TAG=" ${YELLOW}⚡fast${RESET}"

# Line 3: rate limits (only if the payload carries them)
LIMITS=""
FIVE_SEG=$(limit_seg "5h" "$FIVE_H" "$FIVE_H_RESET")
WEEK_SEG=$(limit_seg "7d" "$WEEK" "$WEEK_RESET")
[ -n "$FIVE_SEG" ] && LIMITS="$FIVE_SEG"
[ -n "$WEEK_SEG" ] && LIMITS="${LIMITS:+$LIMITS  ${DIM}│${RESET}  }$WEEK_SEG"

echo -e "${CYAN}[$MODEL]${RESET}${FAST_TAG} 📁 ${DIR##*/}$BRANCH"
COST_FMT=$(printf '$%.2f' "$COST")
CTX_TXT="$(fmt_tok "$IN_TOK")/$(fmt_tok "$WARN_TOK")"
(( WPCT >= 100 )) && CTX_TXT="${BOLD}${RED}${CTX_TXT} OVER${RESET}"
echo -e "${ALERT}${BAR_COLOR}${BAR}${RESET} ${WPCT}% ctx ${CTX_TXT} ${DIM}(${PCT}% of $(fmt_tok "$CTX_MAX"))${RESET} | ${YELLOW}${COST_FMT}${RESET} | ⏱️ ${MINS}m | ${DIM}↓$(fmt_tok "$OUT_TOK")${RESET}"
[ -n "$LIMITS" ] && echo -e "$LIMITS"
exit 0
