package com.example.upipos.connectivity

object NodeRunner {
    // Libraries are loaded by NodeServerManager before calling this
    external fun startNodeWithArguments(arguments: Array<String>): Int
}
