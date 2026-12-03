package com.slidenotes.app.renderer

import com.slidenotes.app.model.*
import kotlin.math.PI
import kotlin.math.sin

data class ElementAnimState(
    val visible: Boolean = true,
    val alpha: Float = 1f,
    val translateXRatio: Float = 0f,
    val translateYRatio: Float = 0f,
    val scale: Float = 1f,
    val rotationDeltaDeg: Float = 0f,
    val clipWipeProgress: Float = 1f,
    val clipWipeDirection: AnimationDirection? = null
)

/**
 * Pure Kotlin animation evaluator for PowerPoint p:timing steps.
 * Computes per-element visual state for any (completedSteps, activeStepIndex, progress).
 */
object SlideAnimationEngine {

    fun evaluateElement(
        elementId: String,
        steps: List<AnimationStep>,
        animationModeEnabled: Boolean,
        completedStepCount: Int,
        activeStepIndex: Int,
        activeStepProgress: Float,
        groupIds: List<String> = emptyList()
    ): ElementAnimState {
        if (!animationModeEnabled || steps.isEmpty()) {
            return ElementAnimState(visible = true, alpha = 1f)
        }

        // Find all effects targeting this element OR any parent group it belongs to
        val targeting = mutableListOf<Pair<Int, AnimationEffect>>()
        for (step in steps) {
            for (effect in step.effects) {
                if (effect.targetElementId == elementId || effect.targetElementId in groupIds) {
                    targeting.add(step.stepIndex to effect)
                }
            }
        }
        if (targeting.isEmpty()) {
            return ElementAnimState(visible = true, alpha = 1f)
        }

        // If the first effect for this element is ENTRANCE, it starts hidden until triggered
        val firstEffect = targeting.first().second
        var visible = firstEffect.animClass != AnimationClass.ENTRANCE
        var alpha = if (visible) 1f else 0f
        var tx = 0f
        var ty = 0f
        var scale = 1f
        var rotDelta = 0f
        var wipeProgress = 1f
        var wipeDirection: AnimationDirection? = null

        val p = activeStepProgress.coerceIn(0f, 1f)
        val eased = easeOutCubic(p)

        for ((stepIdx, effect) in targeting) {
            when {
                // Step already completed (and not currently animating)
                stepIdx < completedStepCount && stepIdx != activeStepIndex -> {
                    when (effect.animClass) {
                        AnimationClass.ENTRANCE -> {
                            visible = true
                            alpha = 1f
                            tx = 0f
                            ty = 0f
                            scale = 1f
                        }
                        AnimationClass.EXIT -> {
                            visible = false
                            alpha = 0f
                        }
                        AnimationClass.EMPHASIS -> {
                            if (effect.type == AnimationType.GROW) {
                                scale = 1.12f
                            }
                        }
                    }
                }
                // Step is currently animating
                stepIdx == activeStepIndex -> {
                    when (effect.animClass) {
                        AnimationClass.ENTRANCE -> {
                            visible = true
                            when (effect.type) {
                                AnimationType.APPEAR -> {
                                    alpha = 1f
                                }
                                AnimationType.FADE -> {
                                    alpha = eased
                                }
                                AnimationType.FLY_IN -> {
                                    alpha = (eased * 1.4f).coerceAtMost(1f)
                                    val dist = 1f - eased
                                    when (effect.direction) {
                                        AnimationDirection.BOTTOM -> ty = dist * 0.55f
                                        AnimationDirection.TOP -> ty = -dist * 0.55f
                                        AnimationDirection.LEFT -> tx = -dist * 0.55f
                                        AnimationDirection.RIGHT -> tx = dist * 0.55f
                                    }
                                }
                                AnimationType.FLOAT_IN -> {
                                    alpha = eased
                                    val dist = 1f - eased
                                    when (effect.direction) {
                                        AnimationDirection.TOP -> ty = -dist * 0.14f
                                        else -> ty = dist * 0.14f
                                    }
                                }
                                AnimationType.ZOOM -> {
                                    alpha = eased
                                    scale = 0.25f + 0.75f * eased
                                }
                                AnimationType.WIPE -> {
                                    alpha = 1f
                                    wipeProgress = eased
                                    wipeDirection = effect.direction
                                }
                                else -> {
                                    alpha = eased
                                }
                            }
                        }
                        AnimationClass.EXIT -> {
                            visible = true
                            when (effect.type) {
                                AnimationType.APPEAR -> {
                                    alpha = if (p < 0.5f) 1f else 0f
                                }
                                AnimationType.FLY_OUT -> {
                                    alpha = (1f - eased).coerceAtLeast(0f)
                                    when (effect.direction) {
                                        AnimationDirection.BOTTOM -> ty = eased * 0.55f
                                        AnimationDirection.TOP -> ty = -eased * 0.55f
                                        AnimationDirection.LEFT -> tx = -eased * 0.55f
                                        AnimationDirection.RIGHT -> tx = eased * 0.55f
                                    }
                                }
                                AnimationType.ZOOM -> {
                                    alpha = 1f - eased
                                    scale = 1f - 0.75f * eased
                                }
                                else -> {
                                    alpha = 1f - eased
                                }
                            }
                        }
                        AnimationClass.EMPHASIS -> {
                            visible = true
                            alpha = 1f
                            when (effect.type) {
                                AnimationType.PULSE -> {
                                    scale = 1f + 0.14f * sin(p * PI).toFloat()
                                }
                                AnimationType.GROW -> {
                                    scale = 1f + 0.12f * eased
                                }
                                AnimationType.SPIN -> {
                                    rotDelta = 360f * eased
                                }
                                else -> {
                                    scale = 1f + 0.10f * sin(p * PI).toFloat()
                                }
                            }
                        }
                    }
                }
            }
        }

        return ElementAnimState(
            visible = visible && alpha > 0.005f,
            alpha = alpha.coerceIn(0f, 1f),
            translateXRatio = tx,
            translateYRatio = ty,
            scale = scale,
            rotationDeltaDeg = rotDelta,
            clipWipeProgress = wipeProgress.coerceIn(0f, 1f),
            clipWipeDirection = wipeDirection
        )
    }

    private fun easeOutCubic(t: Float): Float {
        val inv = 1f - t
        return 1f - inv * inv * inv
    }
}
