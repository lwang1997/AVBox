package com.github.avbox.osc.ui

const val FlatHeroMinSmallestWidthDp = 600

fun flatHeroLayout(smallestWidthDp: Int, widthDp: Int, heightDp: Int): Boolean =
    smallestWidthDp >= FlatHeroMinSmallestWidthDp && widthDp > heightDp
