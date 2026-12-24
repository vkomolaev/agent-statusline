#!/bin/bash
# Global custom status line for Antigravity CLI (agy).
# Mirrors the Claude Code layout with a smooth green -> yellow -> orange -> red -> burgundy gradient.

export PATH="/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:$PATH"
export LC_NUMERIC=C

input=$(cat)
[ -z "$input" ] && exit 0

# Absolute token warning budget (independent of 1M model context window)
WARN_TOK=${AGY_CTX_WARN_TOKENS:-150000}
(( WARN_TOK <= 0 )) && WARN_TOK=150000

# Single jq pass for speed (<15ms total). All values are tab-separated? No, newline-separated
# with explicit defaults so empty lines stay aligned.
parsed=$(printf '%s' "$input" | jq -r '
  def num_or_zero: if type == "number" then . else 0 end;
  def str_or_empty: if type == "string" then . else "" end;

  # Normalize quota entries into array of objects
  (.quota // {} | to_entries | map(
    select((.value | type) == "object" and (.value.disabled // false) != true)
    | {
        key: (.key | ascii_downcase),
        rem: (if (.value.remaining_fraction | type) == "number" then .value.remaining_fraction else null end),
        reset_time: (.value.reset_time // "" | str_or_empty),
        reset_in: (
          if (.value.reset_in_seconds | type) == "number" then (.value.reset_in_seconds | floor)
          elif (.value.reset_time | type) == "string" and (.value.reset_time != "") then
            (((.value.reset_time | sub("\\.[0-9]+"; "") | sub("\\+00:00$"; "Z")) | (try fromdateiso8601 catch null)) as $ep |
             if $ep != null then (($ep - now) | floor) else -1 end)
          else -1 end
        )
      }
    | select(.rem != null)
  )) as $quotas |

  # Active model family hint to pick the matching quota bucket when multiple groups exist
  # Antigravity Pro exposes gemini-5h/gemini-weekly and 3p-5h/3p-weekly (Claude & GPT).
  (((.model.display_name // "") + " " + (.model.id // "")) | ascii_downcase) as $mname |
  (if ($mname | test("gemini|neon|carbon|helium|hydrogen|argon|orchestrator")) then "gemini"
   elif ($mname | test("claude|opus|sonnet|haiku|anthropic|gpt|openai|\\bo[134]\\b")) then "3p"
   else "" end) as $family |

  def pick_bucket($candidates):
    if ($candidates | length) == 0 then null
    elif $family == "gemini" then
      ([$candidates[] | select(.key | contains("gemini"))] | first) // ($candidates | first)
    elif $family == "3p" then
      ([$candidates[] | select(.key | test("3p|claude|gpt|anthropic|openai"))] | first) // ($candidates | first)
    else
      ($candidates | first)
    end;

  ([$quotas[] | select(
    (.key | test("5h|five|5[-_]?hour|hourly"))
    or ((.reset_in > 0 and .reset_in <= 21600) and (.key | test("week|7d|seven|7[-_]?day") | not))
  )]) as $five_list |

  ([$quotas[] | select(
    (.key | test("week|7d|seven|7[-_]?day"))
    or (.reset_in > 21600)
  )]) as $week_list |

  (pick_bucket($five_list)) as $five |
  (pick_bucket($week_list)) as $week |

  # Current input tokens: match Claude style total_input_tokens, fallback to current_usage
  ((.context_window.total_input_tokens | num_or_zero) as $ti |
   if $ti > 0 then $ti
   else
     ((.context_window.current_usage.input_tokens | num_or_zero) +
      (.context_window.current_usage.cache_read_input_tokens | num_or_zero) +
      (.context_window.current_usage.cache_creation_input_tokens | num_or_zero))
   end) as $in_tok |

  [
    (.model.display_name // .model.id // "" | str_or_empty),
    (.model.effort // "" | str_or_empty),
    (.workspace.current_dir // .cwd // "" | str_or_empty),
    ($in_tok | floor | tostring),
    (.context_window.total_output_tokens | num_or_zero | floor | tostring),
    (.context_window.context_window_size | num_or_zero | floor | tostring),
    (.context_window.used_percentage | num_or_zero | floor | tostring),
    (if (.cost.total_usd | type) == "number" then (.cost.total_usd | tostring) else "" end),
    (.cycle_mode // "" | str_or_empty),
    (.agent_state // "idle" | str_or_empty),
    (.task_count | num_or_zero | floor | tostring),
    (if (.subagents | type) == "array" then ([.subagents[] | select(.status == "running")] | length | tostring) else "0" end),
    (if $five != null then (((1 - $five.rem) * 100) | tostring) else "" end),
    (if $five != null then $five.reset_time else "" end),
    (if $five != null then ($five.reset_in | tostring) else "" end),
    (if $week != null then (((1 - $week.rem) * 100) | tostring) else "" end),
    (if $week != null then $week.reset_time else "" end),
    (if $week != null then ($week.reset_in | tostring) else "" end),
    (.plan_tier // "" | str_or_empty)
  ] | join("\u001f")
' 2>/dev/null) || exit 0

IFS=$'\x1f' read -r \
  MODEL EFFORT DIR IN_TOK OUT_TOK CTX_MAX PCT COST_USD CYCLE_MODE AGENT_STATE \
  TASK_COUNT SUB_RUNNING FIVE_USED FIVE_RESET_TIME FIVE_RESET_IN \
  WEEK_USED WEEK_RESET_TIME WEEK_RESET_IN PLAN_TIER <<< "$parsed"

# Defaults in case any numeric field is empty
IN_TOK=${IN_TOK:-0}
OUT_TOK=${OUT_TOK:-0}
CTX_MAX=${CTX_MAX:-0}
PCT=${PCT:-0}
TASK_COUNT=${TASK_COUNT:-0}
SUB_RUNNING=${SUB_RUNNING:-0}

# ─── ANSI 256-color palette (works in WebStorm, Ghostty, iTerm2, Terminal.app, tmux) ──
RESET='\033[0m'
BOLD='\033[1m'
DIM='\033[2m'
CYAN='\033[38;5;45m'
PURPLE='\033[38;5;141m'
YELLOW='\033[38;5;220m'
GREEN='\033[38;5;40m'
GRAY='\033[38;5;244m'
RED='\033[38;5;196m'
BURGUNDY='\033[38;5;124m'
DARK_BURGUNDY='\033[38;5;88m'

# Smooth green -> lime -> yellow -> orange -> red -> burgundy ramp
color_for_pct() {
  local v=$1
  if   (( v < 30 ));  then printf '\033[38;5;40m'   # bright green
  elif (( v < 50 ));  then printf '\033[38;5;77m'   # spring green
  elif (( v < 65 ));  then printf '\033[38;5;118m'  # lime green
  elif (( v < 80 ));  then printf '\033[38;5;184m'  # yellow-green
  elif (( v < 90 ));  then printf '\033[38;5;220m'  # yellow
  elif (( v < 100 )); then printf '\033[38;5;208m'  # orange
  elif (( v < 130 )); then printf '\033[38;5;196m'  # bright red (150k..195k)
  elif (( v < 160 )); then printf '\033[1;38;5;124m' # bold burgundy-red (195k..240k)
  else                     printf '\033[1;38;5;88m'  # bold deep burgundy (240k+)
  fi
}

# Limit bucket color (0..100% scale)
color_for_limit() {
  local v=$1
  if   (( v < 30 )); then printf '\033[38;5;40m'    # green
  elif (( v < 50 )); then printf '\033[38;5;118m'   # lime
  elif (( v < 65 )); then printf '\033[38;5;184m'   # yellow-green
  elif (( v < 75 )); then printf '\033[38;5;220m'   # yellow
  elif (( v < 85 )); then printf '\033[38;5;208m'   # orange
  elif (( v < 95 )); then printf '\033[38;5;196m'   # red
  else                    printf '\033[1;38;5;124m' # bold burgundy-red
  fi
}

icon_for_limit() {
  local v=$1
  if   (( v < 40 )); then printf '🟢'
  elif (( v < 70 )); then printf '🟡'
  elif (( v < 85 )); then printf '🟠'
  else                    printf '🔴'
  fi
}

color_for_effort() {
  local e
  e=$(printf '%s' "$1" | tr '[:upper:]' '[:lower:]')
  case "$e" in
    low)             printf '\033[38;5;40m' ;;
    medium|med)      printf '\033[38;5;220m' ;;
    high)            printf '\033[38;5;208m' ;;
    extra|xhigh|max) printf '\033[1;38;5;196m' ;;
    *)               printf '%s' "$GRAY" ;;
  esac
}

fmt_tok() {
  local n=${1:-0}
  if (( n >= 1000000 )); then
    printf '%d.%dM' $(( n / 1000000 )) $(( (n % 1000000) / 100000 ))
  elif (( n >= 1000 )); then
    printf '%d.%dk' $(( n / 1000 )) $(( (n % 1000) / 100 ))
  else
    printf '%d' "$n"
  fi
}

# Parse ISO-8601 UTC timestamp to unix epoch (macOS BSD date + GNU date fallback)
iso_to_epoch() {
  local ts=$1 clean
  [ -z "$ts" ] && return 1
  clean="${ts%%.*}"
  clean="${clean%+00:00}"
  [[ "$clean" != *Z ]] && clean="${clean}Z"
  date -j -u -f "%Y-%m-%dT%H:%M:%SZ" "$clean" +%s 2>/dev/null \
    || date -u -d "$ts" +%s 2>/dev/null
}

fmt_delta() {
  local delta=$1 d h m
  (( delta <= 0 )) && { printf 'now'; return; }
  d=$(( delta / 86400 ))
  h=$(( (delta % 86400) / 3600 ))
  m=$(( (delta % 3600) / 60 ))
  if   (( d > 0 )); then printf '%dd %dh' "$d" "$h"
  elif (( h > 0 )); then printf '%dh %dm' "$h" "$m"
  else                   printf '%dm' "$m"
  fi
}

limit_seg() {
  local label=$1 used_raw=$2 reset_time=$3 reset_in=$4
  [ -z "$used_raw" ] && return

  local used left color icon now epoch delta countdown clock
  used=$(printf '%.0f' "$used_raw")
  (( used < 0 )) && used=0
  (( used > 100 )) && used=100
  left=$(( 100 - used ))
  color=$(color_for_limit "$used")
  icon=$(icon_for_limit "$used")

  now=$(date +%s)
  epoch=""
  if [ -n "$reset_time" ]; then
    epoch=$(iso_to_epoch "$reset_time" || true)
  fi
  if [ -n "$epoch" ] && [[ "$epoch" =~ ^[0-9]+$ ]]; then
    delta=$(( epoch - now ))
  elif [ -n "$reset_in" ] && [[ "$reset_in" =~ ^-?[0-9]+$ ]] && (( reset_in >= 0 )); then
    delta=$reset_in
    epoch=$(( now + reset_in ))
  else
    delta=""
  fi

  countdown=""
  clock=""
  if [ -n "$delta" ]; then
    countdown=$(fmt_delta "$delta")
  fi
  if [ -n "$epoch" ] && [[ "$epoch" =~ ^[0-9]+$ ]]; then
    clock="↺$(date -r "$epoch" +%H:%M 2>/dev/null || date -d "@$epoch" +%H:%M 2>/dev/null)"
  fi

  local meta="left ${left}%"
  [ -n "$countdown" ] && meta="${meta} · ${countdown}"
  [ -n "$clock" ] && meta="${meta} ${clock}"

  printf '%s %s%s %d%%%s %s(%s)%s' "$icon" "$color" "$label" "$used" "$RESET" "$DIM" "$meta" "$RESET"
}

# ─── Line 1: Model (+ effort), project dir, git branch ───────────────────────
MODEL_BASE="$MODEL"
PARSED_EFFORT=""
if [[ "$MODEL" =~ ^(.*)[[:space:]]\((Low|Medium|High|Extra|XHigh|Max|low|medium|high|extra|xhigh|max)\)$ ]]; then
  MODEL_BASE="${BASH_REMATCH[1]}"
  PARSED_EFFORT="${BASH_REMATCH[2]}"
fi
[ -z "$EFFORT" ] && EFFORT="$PARSED_EFFORT"

MODEL_TAG=""
if [ -n "$MODEL_BASE" ]; then
  if [ -n "$EFFORT" ]; then
    EC=$(color_for_effort "$EFFORT")
    MODEL_TAG="${CYAN}[${MODEL_BASE}${RESET} ${GRAY}·${RESET} ${EC}${EFFORT}${RESET}${CYAN}]${RESET}"
  else
    MODEL_TAG="${CYAN}[${MODEL_BASE}]${RESET}"
  fi
fi

DIR_NAME=""
if [ -n "$DIR" ]; then
  DIR_NAME="${DIR##*/}"
  [ -z "$DIR_NAME" ] && DIR_NAME="$DIR"
fi

BRANCH=""
if [ -n "$DIR" ] && [ -d "$DIR" ]; then
  b=$(git -C "$DIR" branch --show-current 2>/dev/null)
  if [ -z "$b" ]; then
    b=$(git -C "$DIR" rev-parse --short HEAD 2>/dev/null)
  fi
  [ -n "$b" ] && BRANCH=" ${GRAY}|${RESET} 🌿 ${PURPLE}${b}${RESET}"
fi

LINE1=""
[ -n "$MODEL_TAG" ] && LINE1="$MODEL_TAG"
[ -n "$DIR_NAME" ] && LINE1="${LINE1:+$LINE1 }📁 ${DIR_NAME}"
LINE1="${LINE1}${BRANCH}"
[ -n "$LINE1" ] && printf '%b\n' "$LINE1"

# ─── Line 2: 150k token progress bar (smooth color ramp) + stats ─────────────
WPCT=$(( IN_TOK * 100 / WARN_TOK ))
BAR_COLOR=$(color_for_pct "$WPCT")

ALERT=""
if (( WPCT >= 130 )); then
  ALERT="${BURGUNDY}🟥${RESET} "
elif (( WPCT >= 100 )); then
  ALERT="${RED}🟥${RESET} "
fi

BAR_LEN=10
FILLED=$(( WPCT / 10 ))
(( FILLED > BAR_LEN )) && FILLED=$BAR_LEN
(( FILLED < 0 )) && FILLED=0
EMPTY=$(( BAR_LEN - FILLED ))
FILL=""; PAD=""
(( FILLED > 0 )) && printf -v FILL "%${FILLED}s"
(( EMPTY > 0 )) && printf -v PAD "%${EMPTY}s"
BAR="${BAR_COLOR}${FILL// /█}${DIM}${PAD// /░}${RESET}"

CTX_TXT="$(fmt_tok "$IN_TOK")/$(fmt_tok "$WARN_TOK")"
if (( WPCT >= 130 )); then
  CTX_TXT="${BOLD}${BURGUNDY}${CTX_TXT} OVER${RESET}"
elif (( WPCT >= 100 )); then
  CTX_TXT="${BOLD}${RED}${CTX_TXT} OVER${RESET}"
fi

LINE2="${ALERT}${BAR} ${BAR_COLOR}${WPCT}%${RESET} ctx ${CTX_TXT}"
if (( CTX_MAX > 0 )); then
  LINE2="${LINE2} ${DIM}(${PCT}% of $(fmt_tok "$CTX_MAX"))${RESET}"
fi
if [ -n "$COST_USD" ]; then
  COST_FMT=$(printf '$%.2f' "$COST_USD" 2>/dev/null)
  [ -n "$COST_FMT" ] && LINE2="${LINE2} ${GRAY}|${RESET} ${YELLOW}${COST_FMT}${RESET}"
fi
LINE2="${LINE2} ${GRAY}|${RESET} ${DIM}↓$(fmt_tok "$OUT_TOK")${RESET}"
printf '%b\n' "$LINE2"

# ─── Line 3: Rate limits (5h and 7d, colored + percentages + reset) ───────────
LIMITS=""
FIVE_SEG=$(limit_seg "5h" "$FIVE_USED" "$FIVE_RESET_TIME" "$FIVE_RESET_IN")
WEEK_SEG=$(limit_seg "7d" "$WEEK_USED" "$WEEK_RESET_TIME" "$WEEK_RESET_IN")
[ -n "$FIVE_SEG" ] && LIMITS="$FIVE_SEG"
[ -n "$WEEK_SEG" ] && LIMITS="${LIMITS:+$LIMITS  ${DIM}│${RESET}  }$WEEK_SEG"
[ -n "$LIMITS" ] && printf '%b\n' "$LIMITS"

# ─── Line 4: Mode / active tasks / subagents (only when notable) ─────────────
EXTRAS=""
case "$CYCLE_MODE" in
  auto)         EXTRAS="${YELLOW}▸▸ auto mode on${RESET} ${DIM}(shift+tab to cycle)${RESET}" ;;
  accept-edits) EXTRAS="${GREEN}▸▸ accept-edits on${RESET} ${DIM}(shift+tab to cycle)${RESET}" ;;
  plan)         EXTRAS="${CYAN}▸▸ plan mode${RESET} ${DIM}(shift+tab to cycle)${RESET}" ;;
esac
(( TASK_COUNT > 0 )) && EXTRAS="${EXTRAS:+$EXTRAS  ${DIM}│${RESET}  }${CYAN}⚙ ${TASK_COUNT} task(s)${RESET}"
(( SUB_RUNNING > 0 )) && EXTRAS="${EXTRAS:+$EXTRAS  ${DIM}│${RESET}  }${PURPLE}◇ ${SUB_RUNNING} agent(s)${RESET}"
[ "$AGENT_STATE" = "error" ] && EXTRAS="${EXTRAS:+$EXTRAS  ${DIM}│${RESET}  }${RED}✖ error${RESET}"
[ -n "$EXTRAS" ] && printf '%b\n' "$EXTRAS"

exit 0
