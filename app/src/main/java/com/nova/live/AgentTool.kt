package com.nova.live

import android.content.Context
import org.json.JSONObject

object AgentTool {

    fun run(context: Context, goal: String, maxSteps: Int): JSONObject =
        AgentEngine.run(
            context,
            AgentEngine.Params(
                goal = goal,
                maxSteps = if (maxSteps <= 0) null else maxSteps,
                source = "chat"
            )
        )

    fun run(context: Context, args: JSONObject): JSONObject =
        AgentEngine.run(
            context,
            AgentEngine.Params(
                goal = args.optString("goal"),
                maxSteps = args.optInt("max_steps", 0).takeIf { it > 0 },
                answers = args.optString("answers"),
                resume = args.optBoolean("resume"),
                source = "chat"
            )
        )
}
