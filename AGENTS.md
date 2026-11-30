# Shell preference

On Windows, use Git Bash at `C:\dev\Git\bin\bash.exe` for routine development commands by default. The integrated terminal is already configured as Git Bash. If the command tool's shell parameter resolves to WSL or another shell, invoke this exact Git Bash executable through the default PowerShell launcher using `& 'C:\dev\Git\bin\bash.exe' -c '<bash command>'`, with proper quoting. Use PowerShell directly when Windows-specific operations require it. Do not claim that the agent runtime's native default shell has changed unless verified.

# Commit and push after every task

After completing any task that changes tracked files or adds files intended for the repository, commit the task's changes and push the commit to the configured remote on the task branch before reporting completion. This applies to code, tests, documentation, and configuration. Stage only changes made for the current task. If the task produces no repository changes, no commit is required.

Verify that the task's commit is present on the remote branch, then include the commit hash and remote branch in the final response. If the push is blocked, report the specific blocker and whether the local commit was created.
