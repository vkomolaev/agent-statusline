#!/bin/sh
# Saves the agent status for the IDE panel, then runs the previous status line command.
# Usage: statusline.sh AGENT PREVIOUS_COMMAND_FILE
input=$(cat; printf x)
input=${input%x}
if [ -n "$AGENT_STATUS_FILE" ]; then
  out=$AGENT_STATUS_FILE.$1
  (
    umask 077
    mkdir -p "${out%/*}" && printf '%s' "$input" > "$out.$$" && mv -f "$out.$$" "$out" || rm -f "$out.$$"
  ) > /dev/null 2>&1
fi
[ -f "$2" ] || exit 0
printf '%s' "$input" 2> /dev/null | sh "$2"
