# Extract from JiuwenSwarm scripts/e2e_telemetry_trace.py
# Source commit 78e161752e4a9db4f8bcd28b5b178cff76a4217a
# Source SHA256 2102fec3e90169ed55b92cd2ac705a12ba08f97414d4ca13c7adcc33ebd29a3f
EXPECTED_METRICS = {
    "jiuwenclaw.request.duration",
    "jiuwenclaw.request.count",
    "jiuwenclaw.request.error.count",
    "jiuwenclaw.agent.duration",
    "gen_ai.client.operation.duration",
    "gen_ai.client.operation.count",
    "gen_ai.client.token.usage",
    "gen_ai.tool.duration",
    "gen_ai.tool.call.count",
    "gen_ai.tool.error.count",
    "jiuwenclaw.session.active",
    "jiuwenclaw.session.created.count",
    "jiuwenclaw.session.state",
    "jiuwenclaw.session.stuck",
    "jiuwenclaw.session.stuck_age_ms",
    "gen_ai.skill.call.count",
    "gen_ai.skill.duration",
    "gen_ai.skill.error.count",
    "gen_ai.tool.token.usage",
    "gen_ai.skill.token.usage",
    "gen_ai.client.token.first_token_duration",
}
