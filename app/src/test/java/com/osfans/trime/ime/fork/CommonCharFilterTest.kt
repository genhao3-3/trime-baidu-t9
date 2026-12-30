/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.fork

import io.kotest.core.spec.style.BehaviorSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

class CommonCharFilterTest :
    BehaviorSpec({
        Given("the GB2312 level-1 + level-2 table plus colloquial extras") {
            Then("level-2 characters count as common") {
                // 浏 is GB2312 level 2: with the old level-1-only table
                // 浏览器 was treated as rare and hidden.
                CommonCharFilter.isCommon("浏览器") shouldBe true
                CommonCharFilter.isCommon("亍") shouldBe true
                CommonCharFilter.isCommon("嗯") shouldBe true
            }

            Then("colloquial extras outside GB2312 stay common") {
                CommonCharFilter.isCommon("囧") shouldBe true
                CommonCharFilter.isCommon("欸") shouldBe true
            }

            Then("characters outside the table are rare") {
                CommonCharFilter.isCommon("龘") shouldBe false
                CommonCharFilter.isCommon("你龘") shouldBe false
                CommonCharFilter.isCommon("𠀀") shouldBe false
            }

            Then("text without CJK counts as common") {
                CommonCharFilter.isCommon("abc123") shouldBe true
                CommonCharFilter.isCommon("") shouldBe true
            }
        }

        Given("a candidate list mixing common and rare") {
            val texts = listOf("龘", "浏览器", "龘龘", "你好", "abc", "囧")

            Then("rare candidates move to the end, nothing is deleted") {
                val sorted = CommonCharFilter.sortedIndices(texts)
                sorted shouldContainExactly listOf(1, 3, 4, 5, 0, 2)
                sorted.sorted() shouldContainExactly texts.indices.toList()
            }

            Then("an all-rare list keeps its original order") {
                CommonCharFilter.sortedIndices(listOf("龘", "𠀀")) shouldContainExactly
                    listOf(0, 1)
            }

            Then("an empty list stays empty") {
                CommonCharFilter.sortedIndices(emptyList()) shouldContainExactly emptyList()
            }
        }

        Given("the space target") {
            Then("it is the sorted first while the highlight is unmoved") {
                CommonCharFilter.updateSpaceTarget(listOf(2, 0, 1), highlighted = 0)
                CommonCharFilter.spaceTargetIndex() shouldBe 2
            }

            Then("it clears once the user moves the highlight") {
                CommonCharFilter.updateSpaceTarget(listOf(2, 0, 1), highlighted = 1)
                CommonCharFilter.spaceTargetIndex() shouldBe -1
            }

            Then("it clears on an empty candidate list") {
                CommonCharFilter.updateSpaceTarget(emptyList(), highlighted = 0)
                CommonCharFilter.spaceTargetIndex() shouldBe -1
            }
        }
    })
