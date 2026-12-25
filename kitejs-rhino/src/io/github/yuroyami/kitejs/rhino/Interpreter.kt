/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

import io.github.yuroyami.kitejs.api.KBigInt
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_CALLSPECIAL
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_CALLSPECIAL_OPTIONAL
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_PARAMETER_VALUE
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_INITIALIZE_PARAMETER
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_ENTER_FUNCTION_BODY
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_INIT_BLOCK_FUNCTION
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_ANNEX_B_COPY
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_LOCAL_STORE
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_RESULT_RESTORE
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_RESULT_SAVE
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_CREATE_ITERATION_SCOPE
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_DESTRUCTURE
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_ENUM_CLOSE
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_OPTIONAL_CALL_LOOKUP
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_CALL_ON_SUPER
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_CLOSURE_EXPR
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_CLOSURE_STMT
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_DEBUGGER
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_DELNAME
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_DELPROP_SUPER
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_DUP
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_DUP2
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_ELEM_AND_THIS
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_ELEM_AND_THIS_OPTIONAL
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_ELEM_INC_DEC
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_ENTERDQ
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_GENERATOR
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_GENERATOR_END
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_GENERATOR_RETURN
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_GENERATOR_RETURN_RESULT
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_GETVAR1
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_GOSUB
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_IFEQ_POP
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_IF_NOT_NULL_UNDEF
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_IF_NULL_UNDEF
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_INTNUMBER
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_LEAVEDQ
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_LINE
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_LITERAL_GETTER
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_LITERAL_KEY_SET
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_LITERAL_NEW_ARRAY
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_LITERAL_NEW_OBJECT
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_LITERAL_SET
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_LITERAL_SETTER
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_LOCAL_CLEAR
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_METHOD_EXPR
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_NAME_AND_THIS
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_NAME_AND_THIS_OPTIONAL
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_NAME_INC_DEC
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_ONE
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_POP
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_POP_RESULT
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_PROP_AND_THIS
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_PROP_AND_THIS_OPTIONAL
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_PROP_INC_DEC
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_REF_INC_DEC
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_REG_BIGINT1
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_REG_BIGINT2
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_REG_BIGINT4
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_REG_BIGINT_C0
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_REG_BIGINT_C1
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_REG_BIGINT_C2
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_REG_BIGINT_C3
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_REG_IND1
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_REG_IND2
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_REG_IND4
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_REG_IND_C0
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_REG_IND_C1
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_REG_IND_C2
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_REG_IND_C3
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_REG_IND_C4
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_REG_IND_C5
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_REG_STR1
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_REG_STR2
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_REG_STR4
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_REG_STR_C0
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_REG_STR_C1
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_REG_STR_C2
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_REG_STR_C3
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_RETSUB
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_RETUNDEF
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_SCOPE_LOAD
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_SCOPE_SAVE
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_SETCONST
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_SETCONSTVAR
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_SETCONSTVAR1
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_SETVAR1
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_SHORTNUMBER
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_SPARE_ARRAYLIT
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_CALL_SPREAD
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_NEW_SPREAD
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_INITCONST
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_INITCONSTVAR
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_CLASS_BEGIN
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_CLASS_CTOR
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_CLASS_ELEMENT
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_CLASS_END
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_NEW_TARGET
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_SUPER_CTOR
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_SUPER_CALL
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_SUPER_CALL_SPREAD
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_SPREAD
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_STARTSUB
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_SWAP
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_TAIL_CALL
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_TEMPLATE_LITERAL_CALLSITE
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_TYPEOFNAME
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_UNDEF
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_VALUE_AND_THIS
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_VALUE_AND_THIS_OPTIONAL
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_VAR_INC_DEC
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_YIELD_STAR
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_AWAIT
import io.github.yuroyami.kitejs.rhino.Icode.Companion.Icode_ZERO
import io.github.yuroyami.kitejs.rhino.Icode.Companion.MIN_ICODE
import io.github.yuroyami.kitejs.rhino.ast.FunctionNode
import io.github.yuroyami.kitejs.rhino.ast.ScriptNode

/**
 * The interpreter: the one [Evaluator] this engine has. It runs the icode `CodeGenerator` emits,
 * one call frame per script function, with the frames linked so an exception or a `yield` can
 * unwind them without touching the host stack.
 *
 * Upstream keeps a table of one object per opcode; this port dispatches with a `when` over the same
 * opcodes, which is what older Rhino did. The cases are the same code.
 *
 * Continuations (`NativeContinuation`, `captureContinuation`) are not ported.
 */
@RhinoInternals
public class Interpreter : Evaluator {

    /** What [compile] hands back and the create methods take. */
    internal class CompilationResult<T : ScriptOrFn<T>>(val descriptor: JSDescriptor<T>, val homeObject: Scriptable?)

    override fun compile(compilerEnv: CompilerEnvirons, tree: ScriptNode, rawSource: String, returnFunction: Boolean): Any {
        val cgen = CodeGenerator<JSFunction>()
        val itsData = cgen.compile(compilerEnv, tree, rawSource, returnFunction)
        return CompilationResult(itsData, compilerEnv.homeObject())
    }

    @Suppress("UNCHECKED_CAST")
    override fun createScriptObject(bytecode: Any, staticSecurityDomain: Any?): Script {
        val r = bytecode as CompilationResult<JSScript>
        return JSFunction.createScript(r.descriptor, r.homeObject, staticSecurityDomain)
    }

    @Suppress("UNCHECKED_CAST")
    override fun createFunctionObject(cx: Context, scope: Scriptable, bytecode: Any, staticSecurityDomain: Any?): Function {
        val r = bytecode as CompilationResult<JSFunction>
        return JSFunction.createFunction(cx, scope, r.descriptor, r.homeObject, staticSecurityDomain)
    }

    override fun captureStackInfo(ex: RhinoException) {
        val cx = Context.getCurrentContext()
        val frame = cx?.lastInterpreterFrame as CallFrame?
        if (frame == null) {
            ex.interpreterStackInfo = null
        } else {
            ex.interpreterStackInfo = frame
            ex.interpreterLineData = frame.pcSourceLineStart
        }
    }

    override fun getSourcePositionFromStack(cx: Context, linep: IntArray): String? {
        val frame = cx.lastInterpreterFrame as CallFrame
        linep[0] = currentLine(frame)
        return frame.fnOrScript.descriptor!!.sourceName
    }

    /** There is no host stack trace to patch off the JVM, so the trace comes back as given. */
    override fun getPatchedStack(ex: RhinoException, nativeStackTrace: String): String = nativeStackTrace

    override fun getScriptStack(ex: RhinoException): List<String> =
        getScriptStackElements(ex).map { group -> buildString { for (e in group) { e.renderJavaStyle(this); append('\n') } } }

    override fun setEvalScriptFlag(script: Script) {
        throw UnsupportedOperationException()
    }

    /** One activation of a script or function. */
    internal class CallFrame {
        val parentFrame: CallFrame?
        val frameIndex: Int
        val previousInterpreterFrame: CallFrame?
        val parentPC: Int
        var frozen = false
        val fnOrScript: ScriptOrFn<*>
        val idata: InterpreterData<*>
        val stack: Array<Any?>
        val stackAttributes: ByteArray
        val sDbl: DoubleArray
        /** Where the variables live: this frame, or the generator frame it was cloned from. */
        val varSource: CallFrame
        val emptyStackTop: Int
        val useActivation: Boolean
        /** Whether this frame runs strict code, which is what [Context.isStrictMode] answers while it runs. */
        val isStrict: Boolean
        var isContinuationsTopFrame = false
        val thisObj: Scriptable?
        /** The primitive `this` of strict code called on a primitive, which [thisObj] wraps (#78). */
        var thisPrimitive: Any? = null
        var result: Any? = Undefined.instance
        var resultDbl = 0.0
        var pc = 0
        var pcPrevBranch = 0
        var pcSourceLineStart: Int
        var scope: Scriptable? = null
        var savedStackTop: Int
        var savedCallOp = 0
        var throwable: Any? = null

        /**
         * What new.target evaluates to: the constructor `new` named, undefined for a call, and
         * null in code outside every function, where the parser does not let it be written.
         */
        var newTarget: Any? = null

        /** The `this` binding of the derived class constructor this frame runs in, or null. */
        var thisBinding: ThisBinding? = null

        /** The iterators open in array patterns and for-of loops, innermost last, which a throw closes (#83). */
        val openIterators: ArrayList<OpenIterator>?

        val realm: Scriptable

        constructor(cx: Context, thisObj: Scriptable?, fnOrScript: ScriptOrFn<*>, code: InterpreterData<*>, parentFrame: CallFrame?, previousInterpreterFrame: CallFrame?, realm: Scriptable) {
            this.realm = realm
            frameIndex = nextFrameIndex(cx, parentFrame, previousInterpreterFrame)
            idata = code
            useActivation = fnOrScript.descriptor!!.requiresActivationFrame
            isStrict = fnOrScript.descriptor!!.isStrict
            emptyStackTop = idata.itsMaxVars + idata.itsMaxLocals - 1
            val maxFrameArray = idata.itsMaxFrameArray
            if (maxFrameArray != emptyStackTop + idata.itsMaxStack + 1) throw Kit.codeBug()
            stack = arrayOfNulls(maxFrameArray)
            stackAttributes = ByteArray(maxFrameArray)
            sDbl = DoubleArray(maxFrameArray)
            this.fnOrScript = fnOrScript
            varSource = this
            this.thisObj = thisObj
            // OrdinaryCallBindThis: strict code keeps a primitive receiver, sloppy code keeps its wrapper.
            val descriptor = fnOrScript.descriptor!!
            val received = if (descriptor.hasLexicalThis) null else ScriptRuntime.takeReceiver(thisObj)
            thisPrimitive = if (descriptor.hasLexicalThis) (fnOrScript as? JSFunction)?.lexicalThisPrimitive
                else received.takeIf { isStrict }
            this.parentFrame = parentFrame
            this.parentPC = if (parentFrame == null) (previousInterpreterFrame?.pcSourceLineStart ?: -1) else parentFrame.pcSourceLineStart
            this.previousInterpreterFrame = previousInterpreterFrame
            pcSourceLineStart = idata.firstLinePC
            savedStackTop = emptyStackTop
            openIterators = if (code.opensIterators) ArrayList() else null
        }

        /** A copy of a frozen frame with its own stack, for resuming a generator. */
        constructor(original: CallFrame, parentFrame: CallFrame?, previousInterpreterFrame: CallFrame?) {
            realm = original.realm
            if (!original.frozen) throw Kit.codeBug()
            frameIndex = nextFrameIndex(Context.getContext(), parentFrame, previousInterpreterFrame)
            stack = original.stack.copyOf()
            stackAttributes = original.stackAttributes.copyOf()
            sDbl = original.sDbl.copyOf()
            frozen = false
            this.parentFrame = parentFrame
            this.previousInterpreterFrame = previousInterpreterFrame
            if (parentFrame == null) {
                parentPC = previousInterpreterFrame?.pcSourceLineStart ?: -1
            } else {
                parentPC = parentFrame.pcSourceLineStart
            }
            fnOrScript = original.fnOrScript
            idata = original.idata
            varSource = original.varSource
            emptyStackTop = original.emptyStackTop
            useActivation = original.useActivation
            isStrict = original.isStrict
            isContinuationsTopFrame = original.isContinuationsTopFrame
            thisObj = original.thisObj
            thisPrimitive = original.thisPrimitive
            result = original.result
            resultDbl = original.resultDbl
            pc = original.pc
            pcPrevBranch = original.pcPrevBranch
            pcSourceLineStart = original.pcSourceLineStart
            scope = original.scope
            savedStackTop = original.savedStackTop
            savedCallOp = original.savedCallOp
            throwable = original.throwable
            newTarget = original.newTarget
            thisBinding = original.thisBinding
            openIterators = original.openIterators
        }

        /** A copy that shares the stack arrays, to keep the parent chain right for stack traces. */
        constructor(original: CallFrame, parentFrame: CallFrame?, previousInterpreterFrame: CallFrame?, keepFrozen: Boolean) {
            realm = original.realm
            if (!original.frozen) throw Kit.codeBug()
            frameIndex = nextFrameIndex(Context.getContext(), parentFrame, previousInterpreterFrame)
            stack = original.stack
            stackAttributes = original.stackAttributes
            sDbl = original.sDbl
            frozen = keepFrozen
            this.parentFrame = parentFrame
            this.previousInterpreterFrame = previousInterpreterFrame
            if (parentFrame == null) {
                parentPC = previousInterpreterFrame?.pcSourceLineStart ?: -1
            } else {
                parentPC = parentFrame.pcSourceLineStart
            }
            fnOrScript = original.fnOrScript
            idata = original.idata
            varSource = original.varSource
            emptyStackTop = original.emptyStackTop
            useActivation = original.useActivation
            isStrict = original.isStrict
            isContinuationsTopFrame = original.isContinuationsTopFrame
            thisObj = original.thisObj
            thisPrimitive = original.thisPrimitive
            result = original.result
            resultDbl = original.resultDbl
            pc = original.pc
            pcPrevBranch = original.pcPrevBranch
            pcSourceLineStart = original.pcSourceLineStart
            scope = original.scope
            savedStackTop = original.savedStackTop
            savedCallOp = original.savedCallOp
            throwable = original.throwable
            newTarget = original.newTarget
            thisBinding = original.thisBinding
            openIterators = original.openIterators
        }

        fun initializeArgs(cx: Context, callerScope: Scriptable, argsIn: Array<Any?>, argsDblIn: DoubleArray?, boundArgsIn: Array<Any?>?, argShiftIn: Int, argCount: Int, homeObject: Scriptable?) {
            var args = argsIn
            var argsDbl = argsDblIn
            var boundArgs = boundArgsIn
            var argShift = argShiftIn
            val desc = fnOrScript.descriptor!!
            // The array of a rest parameter reads its values from one place, so bound arguments join the others.
            if (useActivation || (desc.hasRestArg && boundArgs != null)) {
                if (argsDbl != null || boundArgs != null) {
                    val blen = boundArgs?.size ?: 0
                    args = getArgsArray(args, argsDbl, boundArgs, blen, argShift, argCount)
                }
                argShift = 0
                argsDbl = null
                boundArgs = null
            }
            if (desc.functionType != 0) {
                scope = fnOrScript.declarationScope
                if (useActivation) {
                    scope =
                        if (desc.functionType == FunctionNode.ARROW_FUNCTION) {
                            ScriptRuntime.createArrowFunctionActivation(fnOrScript as JSFunction, cx, scope!!, args, desc.isStrict, desc.hasRestArg, desc.requiresArgumentObject)
                        } else {
                            ScriptRuntime.createFunctionActivation(fnOrScript as JSFunction, cx, scope!!, args, desc.isStrict, desc.hasRestArg, desc.requiresArgumentObject)
                        }
                }
            } else {
                scope = callerScope
                ScriptRuntime.initScript(fnOrScript, thisObj, cx, scope!!, desc.isEvalFunction)
            }
            if (desc.functionCount != 0 && !desc.isES6Generator && !desc.hasParameterInitialization) {
                if (desc.functionType != 0 && !desc.requiresActivationFrame) throw Kit.codeBug()
                for (i in 0 until desc.functionCount) {
                    if (desc.getFunction(i).functionType == FunctionNode.FUNCTION_STATEMENT) {
                        initFunction(cx, scope!!, desc, i)
                    }
                }
            }
            val varCount = desc.paramAndVarCount
            for (i in 0 until varCount) {
                if (desc.getParamOrVarConst(i)) stackAttributes[i] = ScriptableObject.CONST.toByte()
            }
            var definedArgs = desc.paramCount
            if (definedArgs > argCount) definedArgs = argCount
            var blen = 0
            if (boundArgs != null) {
                blen = minOf(definedArgs, boundArgs.size)
                boundArgs.copyInto(stack, 0, 0, blen)
            }
            args.copyInto(stack, blen, argShift, argShift + definedArgs - blen)
            if (argsDbl != null) argsDbl.copyInto(sDbl, blen, argShift, argShift + definedArgs - blen)
            for (i in definedArgs until idata.itsMaxVars) stack[i] = Undefined.instance
            if (desc.hasRestArg) {
                val offset = desc.paramCount - 1
                val vals: Array<Any?>
                if (argCount >= desc.paramCount) {
                    vals = arrayOfNulls(argCount - offset)
                    var shift = argShift + offset
                    for (valsIdx in vals.indices) {
                        var v = args[shift]
                        if (v === UniqueTag.DOUBLE_MARK) v = ScriptRuntime.wrapNumber(argsDbl!![shift])
                        vals[valsIdx] = v
                        shift++
                    }
                } else {
                    vals = ScriptRuntime.emptyArgs
                }
                stack[offset] = cx.newArray(scope!!, vals)
            }
        }

        fun cloneFrozen(): CallFrame = CallFrame(this, parentFrame, previousInterpreterFrame)

        fun shallowCloneFrozen(newPreviousInterpreterFrame: CallFrame?): CallFrame = CallFrame(this, parentFrame, newPreviousInterpreterFrame, true)

        fun syncStateToFrame(otherFrame: CallFrame) {
            otherFrame.frozen = frozen
            otherFrame.isContinuationsTopFrame = isContinuationsTopFrame
            otherFrame.result = result
            otherFrame.resultDbl = resultDbl
            otherFrame.pc = pc
            otherFrame.pcPrevBranch = pcPrevBranch
            otherFrame.pcSourceLineStart = pcSourceLineStart
            otherFrame.scope = scope
            otherFrame.savedStackTop = savedStackTop
            otherFrame.savedCallOp = savedCallOp
            otherFrame.throwable = throwable
        }

        /** A detached copy, for the generator object to keep. */
        fun captureForGenerator(): CallFrame = CallFrame(this, null, null)
    }

    /** The state a suspended generator resumes with. */
    internal class GeneratorState(val operation: Int, val value: Any?) {
        var returnedException: RuntimeException? = null

        /** Set when an async body returns, with what it returned, which no exception carries. */
        var completed = false
        var completionValue: Any? = null
    }

    /**
     * What a finally block entered by GOSUB keeps in its local: where to go back to, and the
     * result that was pending when it started, which a `return` inside it that a `break` then
     * abandons must not overwrite. Each finally holds its own, as V8 gives each try-finally a
     * result register of its own. A throw entering the block leaves the throwable there
     * instead.
     */
    private class FinallyReturn(val pc: Int, val result: Any?, val resultDbl: Double)

    /** What one instruction tells the loop to do next. Null from the dispatch means "carry on". */
    private sealed class NewState {
        // Plain objects, not data objects: the loop compares them by identity, and a data object
        // would add an `equals` that a `when` on the value calls instead.
        object BreakLoop : NewState()
        object BreakJumplessRun : NewState()
        object BreakWithoutExtension : NewState()
        class YieldResult(val yielding: Any?) : NewState()
        class StateBreakResult(val frame: CallFrame) : NewState()

        /** Go on in [InterpreterState.nextFrame], which a call or a return has set. An object for each call would show in the time of a call. */
        object ContinueInNextFrame : NewState()
        class ThrowableResult(val frame: CallFrame, val throwable: Any?) : NewState()
    }

    /** The registers of the loop, which upstream keeps as locals and passes around. */
    private class InterpreterState(val instructionCounting: Boolean) {
        var stackTop = 0
        var indexReg = -1
        var nextFrame: CallFrame? = null
        var bigIntReg: KBigInt? = null
        var stringReg: String? = null
        var generatorState: GeneratorState? = null
        var throwable: Any? = null
    }

    public companion object {
        // The layout of one entry in the exception table.
        internal const val EXCEPTION_TRY_START_SLOT = 0
        internal const val EXCEPTION_TRY_END_SLOT = 1
        internal const val EXCEPTION_HANDLER_SLOT = 2
        internal const val EXCEPTION_TYPE_SLOT = 3
        internal const val EXCEPTION_LOCAL_SLOT = 4
        internal const val EXCEPTION_SCOPE_SLOT = 5
        internal const val EXCEPTION_SLOT_SIZE = 6

        private const val INVOCATION_COST = 100
        private const val EXCEPTION_COST = 100
        private val undefined: Any = Undefined.instance
        private val DBL_MRK: Any = UniqueTag.DOUBLE_MARK

        private fun getShort(iCode: ByteArray, pc: Int): Int = (iCode[pc].toInt() shl 8) or (iCode[pc + 1].toInt() and 0xFF)

        internal fun getIndex(iCode: ByteArray, pc: Int): Int = ((iCode[pc].toInt() and 0xFF) shl 8) or (iCode[pc + 1].toInt() and 0xFF)

        private fun getInt(iCode: ByteArray, pc: Int): Int =
            (iCode[pc].toInt() shl 24) or ((iCode[pc + 1].toInt() and 0xFF) shl 16) or ((iCode[pc + 2].toInt() and 0xFF) shl 8) or (iCode[pc + 3].toInt() and 0xFF)

        /** The line in the operand at [pc] of an Icode_LINE or Icode_LINE4. */
        private fun lineAt(iCode: ByteArray, pc: Int): Int = if (iCode[pc - 1].toInt() == Icode.Icode_LINE4) getInt(iCode, pc) else getIndex(iCode, pc)

        private fun currentLine(frame: CallFrame): Int = if (frame.pcSourceLineStart >= 0) lineAt(frame.idata.itsICode, frame.pcSourceLineStart) else 0

        /** The line at [pc] that an instruction carries for its exception. */
        private fun lineOperand(frame: CallFrame, pc: Int): Int {
            val line = getIndex(frame.idata.itsICode, pc)
            return if (line == Icode.WIDE_LINE) currentLine(frame) else line
        }

        /** The innermost handler covering the current pc, or -1. */
        private fun getExceptionHandler(frame: CallFrame, onlyFinally: Boolean): Int {
            val exceptionTable = frame.idata.itsExceptionTable ?: return -1
            val pc = frame.pc - 1
            var best = -1
            var bestStart = 0
            var bestEnd = 0
            var i = 0
            while (i != exceptionTable.size) {
                val start = exceptionTable[i + EXCEPTION_TRY_START_SLOT]
                val end = exceptionTable[i + EXCEPTION_TRY_END_SLOT]
                if (start <= pc && pc < end && !(onlyFinally && exceptionTable[i + EXCEPTION_TYPE_SLOT] != 1)) {
                    if (best >= 0) {
                        if (bestEnd < end) {
                            i += EXCEPTION_SLOT_SIZE
                            continue
                        }
                        if (bestStart > start) throw Kit.codeBug()
                        if (bestEnd == end) throw Kit.codeBug()
                    }
                    best = i
                    bestStart = start
                    bestEnd = end
                }
                i += EXCEPTION_SLOT_SIZE
            }
            return best
        }

        /**
         * Closes the iterators that a throw leaves (ECMAScript 2015, 7.4.6): those opened inside the
         * try block of [handler], or every one when no handler in [frame] catches it. What their
         * `return` methods do is ignored, so the throw goes on. [dropOnly] forgets them unclosed,
         * for a throwable no script may see. A generator's `return` is a return completion
         * instead, so the first error its closes raise replaces it and comes back from here.
         */
        private fun closeOpenIterators(cx: Context, frame: CallFrame, handler: Int, dropOnly: Boolean, throwable: Any? = null): RhinoException? {
            val open = frame.openIterators ?: return null
            if (open.isEmpty()) return null
            val table = frame.idata.itsExceptionTable
            val start = if (handler >= 0) table!![handler + EXCEPTION_TRY_START_SLOT] else Int.MIN_VALUE
            val end = if (handler >= 0) table!![handler + EXCEPTION_TRY_END_SLOT] else Int.MAX_VALUE
            var error: RhinoException? = null
            for (i in open.indices.reversed()) {
                val record = open[i]
                if (record.openPc < start || record.openPc >= end) continue
                open.removeAt(i)
                val returning = throwable is NativeGenerator.GeneratorClosedException && error == null
                // A `for await` loop closes its own iterator in a finally block, which can await.
                if (record.isAsync) {
                    record.thrown = !returning
                } else if (!dropOnly) {
                    try {
                        record.close(cx, frame.scope!!, quiet = !returning)
                    } catch (e: RhinoException) {
                        error = e
                    }
                }
            }
            return error
        }

        /** Starts a for-of loop: its enumeration, whose iterator the frame keeps open until the loop ends. */
        private fun openForOf(cx: Context, frame: CallFrame, value: Any?): Any {
            val enumeration = ScriptRuntime.enumInitIterator(value, cx, frame.scope!!, frame.pc - 1)
            frame.openIterators!!.add(ScriptRuntime.enumIterator(enumeration)!!)
            return enumeration
        }

        /** Whether a for-in or for-of loop goes on; a for-of loop that ran out forgets its iterator. */
        private fun enumNext(cx: Context, frame: CallFrame, enumeration: Any?): Boolean {
            val more = ScriptRuntime.enumNext(enumeration, cx)
            if (!more) ScriptRuntime.enumIterator(enumeration)?.let { forget(frame, it) }
            return more
        }

        /** What `this` evaluates to; the scriptable stand-in for undefined must not reach typeof as an object. */
        private fun thisOf(frame: CallFrame): Any? =
            frame.thisPrimitive ?: thisValue(frame).let { if (it === Undefined.SCRIPTABLE_UNDEFINED) Undefined.instance else it }

        /** Forgets [record] once it is done or closed, which is almost always the innermost one. */
        private fun forget(frame: CallFrame, record: OpenIterator) {
            val open = frame.openIterators ?: return
            val i = open.lastIndexOf(record)
            if (i >= 0) open.removeAt(i)
        }

        /**
         * One step of a destructuring pattern (ECMAScript 2015, 12.14.5 and 13.3.3; ECMAScript
         * 2018, 13.3.3.6), on the [count] operands from `stack[first]` on.
         */
        private fun destructure(cx: Context, frame: CallFrame, step: Int, stack: Array<Any?>, first: Int, count: Int, pc: Int): Any? {
            val scope = frame.scope!!
            val operand = stack[first]
            return when (step) {
                Icode.DESTRUCTURE_OPEN -> OpenIterator.open(cx, scope, operand, pc).also { frame.openIterators!!.add(it) }
                Icode.DESTRUCTURE_STEP, Icode.DESTRUCTURE_SKIP -> {
                    val record = operand as OpenIterator
                    val value = record.step(cx, scope, skip = step == Icode.DESTRUCTURE_SKIP)
                    if (value !== Scriptable.NOT_FOUND) return value
                    forget(frame, record)
                    Undefined.instance
                }
                Icode.DESTRUCTURE_REST -> {
                    val record = operand as OpenIterator
                    record.rest(cx, scope).also { forget(frame, record) }
                }
                Icode.DESTRUCTURE_CLOSE -> {
                    val record = operand as OpenIterator
                    forget(frame, record)
                    record.close(cx, scope, quiet = false)
                    Undefined.instance
                }
                Icode.DESTRUCTURE_COERCIBLE -> {
                    if (operand == null || Undefined.isUndefined(operand)) {
                        throw ScriptRuntime.typeErrorById("msg.destruct.not.coercible", ScriptRuntime.toString(operand))
                    }
                    operand
                }
                Icode.DESTRUCTURE_KEY -> ScriptRuntime.toPropertyKey(operand)
                Icode.DESTRUCTURE_ASYNC_OPEN -> OpenIterator.openAsync(cx, scope, operand, pc).also { frame.openIterators!!.add(it) }
                Icode.DESTRUCTURE_ASYNC_NEXT -> (operand as OpenIterator).asyncNext(cx, scope)
                Icode.DESTRUCTURE_ASYNC_STEP -> {
                    val record = operand as OpenIterator
                    val more = record.asyncStep(stack[first + 1])
                    if (!more) forget(frame, record)
                    more
                }
                Icode.DESTRUCTURE_ASYNC_VALUE -> (operand as OpenIterator).asyncValue()
                Icode.DESTRUCTURE_ASYNC_CLOSE -> {
                    // Undefined when opening the iterator threw.
                    val record = operand as? OpenIterator ?: return false
                    forget(frame, record)
                    record.asyncClose(cx, scope)
                }
                Icode.DESTRUCTURE_ASYNC_RESULT -> (operand as OpenIterator).asyncResult()
                Icode.DESTRUCTURE_ASYNC_CLOSED -> {
                    val record = operand as OpenIterator
                    val settled = stack[first + 1]
                    if (!record.thrown) {
                        if (settled is AsyncFunctionDriver.Rejection) {
                            val line = currentLine(frame)
                            throw JavaScriptException(settled.reason, frame.fnOrScript.descriptor!!.sourceName, line)
                        }
                        if (settled !is Scriptable) throw ScriptRuntime.typeErrorById("msg.iterator.result.not.object", ScriptRuntime.toString(settled))
                    }
                    Undefined.instance
                }
                Icode.DESTRUCTURE_COPY_REST -> {
                    // CopyDataProperties with the keys the pattern named excluded.
                    val excluded = HashSet<Any?>()
                    for (i in first + 1 until first + count) excluded.add(ScriptRuntime.toPropertyKey(stack[i]))
                    val from = ScriptRuntime.toObject(cx, scope, operand)
                    val rest = cx.newObject(scope)
                    for (id in AbstractEcmaObjectOperations.ownKeysForEnumeration(from, true)) {
                        if (ScriptRuntime.toPropertyKey(id) in excluded) continue
                        if (!AbstractEcmaObjectOperations.isOwnEnumerable(cx, from, id!!)) continue
                        AbstractEcmaObjectOperations.createDataProperty(cx, rest, id, AbstractEcmaObjectOperations.getForEnumeration(cx, from, id))
                    }
                    rest
                }
                else -> throw Kit.codeBug()
            }
        }

        /** Counts active callers across native reentry before allocating another frame's arrays. */
        private fun nextFrameIndex(cx: Context, parent: CallFrame?, previous: CallFrame?): Int {
            val index = ((parent ?: previous)?.frameIndex ?: -1) + 1
            if (index > cx.maximumInterpreterStackDepth) {
                throw ScriptRuntime.rangeError("Maximum call stack size exceeded")
            }
            return index
        }

        /** How many bytes an instruction takes, including its operands. */
        private fun bytecodeSpan(bytecode: Int): Int {
            when (bytecode) {
                Token.THROW, Token.YIELD, Icode_YIELD_STAR, Icode_AWAIT, Icode.Icode_AWAIT_SETTLED, Icode_GENERATOR, Icode_GENERATOR_END, Icode_GENERATOR_RETURN,
                Icode_GENERATOR_RETURN_RESULT -> return 1 + 2
                Icode_GOSUB, Token.GOTO, Token.IFEQ, Token.IFNE, Icode_IFEQ_POP, Icode_IF_NULL_UNDEF, Icode_IF_NOT_NULL_UNDEF, Icode_LEAVEDQ -> return 1 + 2
                Icode_CALLSPECIAL, Icode_CALLSPECIAL_OPTIONAL -> return 1 + 1 + 1 + 2
                Token.CATCH_SCOPE -> return 1 + 1
                Icode_VAR_INC_DEC, Icode_NAME_INC_DEC, Icode_PROP_INC_DEC, Icode_ELEM_INC_DEC, Icode_REF_INC_DEC,
                Icode.Icode_SUPER_PROP_INC_DEC, Icode.Icode_SUPER_ELEM_INC_DEC -> return 1 + 1
                Icode_SHORTNUMBER -> return 1 + 2
                Icode_INTNUMBER -> return 1 + 4
                Icode_REG_IND1 -> return 1 + 1
                Icode_REG_IND2 -> return 1 + 2
                Icode_REG_IND4 -> return 1 + 4
                Icode_REG_STR1 -> return 1 + 1
                Icode_REG_STR2 -> return 1 + 2
                Icode_REG_STR4 -> return 1 + 4
                Icode_GETVAR1, Icode_SETVAR1, Icode_SETCONSTVAR1 -> return 1 + 1
                Icode_LINE -> return 1 + 2
                Icode.Icode_LINE4 -> return 1 + 4
                Icode_LITERAL_NEW_OBJECT -> return 1 + 1
                Icode_LITERAL_NEW_ARRAY -> return 1 + 1
                Icode_CLASS_CTOR, Icode_CLASS_ELEMENT -> return 1 + 1
                Icode_DESTRUCTURE -> return 1 + 1 + 2
                Icode_REG_BIGINT1 -> return 1 + 1
                Icode_REG_BIGINT2 -> return 1 + 2
                Icode_REG_BIGINT4 -> return 1 + 4
            }
            if (!Icode.validBytecode(bytecode)) throw Kit.codeBug()
            return 1
        }

        /** Every source line the code carries a marker for. */
        internal fun getLineNumbers(desc: JSDescriptor<*>): IntArray {
            var code: JSCode<*>? = desc.code
            val data: InterpreterData<*> =
                if (code is InterpreterData<*>) {
                    code
                } else {
                    code = desc.constructor
                    if (code is InterpreterData<*>) code else throw Kit.codeBug("Attempt to get line number data for non-interpreted code.")
                }
            val presentLines = LinkedHashSet<Int>()
            val iCode = data.itsICode
            var pc = 0
            while (pc != iCode.size) {
                val bytecode = iCode[pc].toInt()
                var span = bytecodeSpan(bytecode)
                if (bytecode == Icode_LITERAL_NEW_ARRAY && (0xFF and iCode[pc + 1].toInt()) == Icode.WIDE_OPERAND) span += 4
                if (bytecode == Icode_LINE) {
                    if (span != 3) throw Kit.codeBug()
                    presentLines.add(getIndex(iCode, pc + 1))
                }
                if (bytecode == Icode.Icode_LINE4) presentLines.add(getInt(iCode, pc + 1))
                pc += span
            }
            return presentLines.toIntArray()
        }

        internal fun getScriptStackElements(ex: RhinoException): Array<Array<ScriptStackElement>> {
            var frame = ex.interpreterStackInfo as CallFrame? ?: return emptyArray()
            val list = ArrayList<Array<ScriptStackElement>>()
            var calleeFrame: CallFrame? = null
            while (true) {
                var callerFrame: CallFrame? = frame
                val group = ArrayList<ScriptStackElement>()
                while (callerFrame != null) {
                    val idata = callerFrame.idata
                    val desc = callerFrame.fnOrScript.descriptor!!
                    val pc = if (calleeFrame == null) ex.interpreterLineData else calleeFrame.parentPC
                    val lineNumber = if (pc >= 0) lineAt(idata.itsICode, pc) else -1
                    val functionName = if (desc.name.isNotEmpty()) desc.name else null
                    calleeFrame = callerFrame
                    callerFrame = callerFrame.parentFrame
                    group.add(ScriptStackElement(desc.sourceName ?: "", functionName, lineNumber))
                }
                list.add(group.toTypedArray())
                frame = calleeFrame!!.previousInterpreterFrame ?: break
            }
            return list.toTypedArray()
        }

        private fun initFunction(cx: Context, scope: Scriptable, parent: JSDescriptor<*>, index: Int) {
            val fn = JSFunction.createFunction(cx, scope, parent, index, null)
            ScriptRuntime.initFunction(cx, scope, fn, fn.descriptor.functionType, parent.isEvalFunction)
        }

        internal fun <T : ScriptOrFn<T>> interpret(ifun: T, idata: InterpreterData<T>, cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>, newTarget: Any?): Any? {
            if (!ScriptRuntime.hasTopCall(cx)) throw Kit.codeBug()
            val frame = cx.withRealm(ifun.declarationScope ?: scope) {
                cx.checkInterpreterInvocation()
                // A call from native code, such as a forEach callback or a Promise reaction, is
                // charged before any frame exists to unwind.
                cx.addInstructionCount(INVOCATION_COST)
                initFrame(cx, scope, thisObj, ifun.homeObject, args, null, null, 0, args.size, ifun, idata, null, newTarget)
            }
            frame.isContinuationsTopFrame = cx.isContinuationsTopCall
            cx.isContinuationsTopCall = false
            val result = interpretLoop(cx, frame, null)
            val binding = frame.thisBinding
            if (binding != null && ifun.descriptor!!.isDerivedConstructor) return ClassRuntime.derivedConstructResult(result, binding)
            return result
        }

        internal fun resumeGenerator(cx: Context, scope: Scriptable, operation: Int, savedState: Any?, value: Any?): Any? {
            cx.checkInterpreterInvocation()
            val frame = savedState as CallFrame
            val activeFrame = frame.shallowCloneFrozen(cx.lastInterpreterFrame as CallFrame?)
            try {
                val generatorState = GeneratorState(operation, value)
                if (operation == NativeGenerator.GENERATOR_CLOSE) {
                    try {
                        val result = interpretLoop(cx, activeFrame, generatorState)
                        // A finally block that returns or leaves a loop ends the body normally.
                        if (frame.fnOrScript.descriptor!!.isES6Generator) generatorState.returnedException?.let { throw it }
                        return result
                    } catch (e: NativeGenerator.GeneratorClosedException) {
                        throw e
                    } catch (e: RuntimeException) {
                        if (e !== value) throw e
                    }
                    return Undefined.instance
                }
                val result = interpretLoop(cx, activeFrame, generatorState)
                generatorState.returnedException?.let { throw it }
                return result
            } finally {
                activeFrame.syncStateToFrame(frame)
            }
        }

        /**
         * Runs an async body from where it is suspended, with [operation] and [value] as an
         * awaited promise settled. Returns an [AsyncFunctionDriver.AwaitRequest] when the body
         * reaches an `await`, or what the body returned; a throw comes out as one.
         */
        internal fun resumeAsync(cx: Context, operation: Int, savedState: Any?, value: Any?): Any? {
            cx.checkInterpreterInvocation()
            val frame = savedState as CallFrame
            val activeFrame = frame.shallowCloneFrozen(cx.lastInterpreterFrame as CallFrame?)
            try {
                val generatorState = GeneratorState(operation, value)
                val result = interpretLoop(cx, activeFrame, generatorState)
                return if (generatorState.completed) generatorState.completionValue else result
            } finally {
                activeFrame.syncStateToFrame(frame)
            }
        }

        private fun interpretLoop(cx: Context, frameIn: CallFrame?, throwableIn: Any?): Any? {
            val oldFrame = cx.lastInterpreterFrame
            val oldRealm = cx.currentRealm
            var frame = frameIn!!
            cx.currentRealm = frame.realm
            var throwable = throwableIn
            cx.interpreterInvocationDepth++
            try {
                val instructionCounting = cx.instructionThreshold != 0
                var indexReg = -1
                var generatorState: GeneratorState? = null
                if (throwable != null) {
                    if (throwable is GeneratorState) {
                        generatorState = throwable
                        enterFrame(cx, frame, ScriptRuntime.emptyArgs, true)
                        throwable = null
                    } else {
                        throw Kit.codeBug()
                    }
                }
                var interpreterResult: Any? = null
                var interpreterResultDbl = 0.0

                val state = InterpreterState(instructionCounting)
                stateLoop@ while (true) {
                    cx.currentRealm = frame.realm
                    var jsThrowable: Any? = null
                    try {
                        if (throwable != null) {
                            frame = processThrowable(cx, throwable, frame, indexReg, instructionCounting)
                            throwable = frame.throwable
                            frame.throwable = null
                        } else if (generatorState == null && frame.frozen) {
                            throw Kit.codeBug()
                        }
                        val result = interpretFunction(cx, frame, throwable, generatorState, indexReg, state)
                        if (result === NewState.ContinueInNextFrame) {
                            frame = state.nextFrame!!
                            indexReg = state.indexReg
                            continue@stateLoop
                        }
                        when (result) {
                            is NewState.StateBreakResult -> {
                                frame = result.frame
                                interpreterResult = frame.result
                                interpreterResultDbl = frame.resultDbl
                                break@stateLoop
                            }
                            is NewState.YieldResult -> return result.yielding
                            is NewState.ThrowableResult -> {
                                frame = result.frame
                                jsThrowable = result.throwable
                            }
                            else -> throw Kit.codeBug()
                        }
                    } catch (ex: Throwable) {
                        if (throwable != null) throw IllegalStateException(ex)
                        jsThrowable = ex
                    }
                    throwable = jsThrowable ?: throw Kit.codeBug()
                    // The host ran out of stack below this loop, which is the script's own deep recursion.
                    if (throwable is Throwable && isHostStackOverflow(throwable)) {
                        throwable = ScriptRuntime.rangeError("Maximum call stack size exceeded")
                    }

                    // What script can see of this throwable: a catch clause, only finally blocks,
                    // or nothing at all.
                    val exCatchState = 2
                    val exFinallyState = 1
                    val exNoJsState = 0
                    var exState = when {
                        // No script code runs once the budget or the hook stopped the script.
                        cx.stop != null -> exNoJsState
                        generatorState != null && generatorState.operation == NativeGenerator.GENERATOR_CLOSE && throwable === generatorState.value -> exFinallyState
                        throwable is JavaScriptException || throwable is EcmaError || throwable is EvaluatorException -> exCatchState
                        throwable is RuntimeException -> exFinallyState
                        throwable is Error -> exNoJsState
                        else -> exFinallyState
                    }
                    if (instructionCounting) {
                        try {
                            addInstructionCount(cx, frame, EXCEPTION_COST)
                        } catch (ex: RuntimeException) {
                            throwable = ex
                            exState = if (cx.stop != null) exNoJsState else exFinallyState
                        } catch (ex: Error) {
                            throwable = ex
                            exState = exNoJsState
                        }
                    }
                    var f: CallFrame? = frame
                    while (true) {
                        if (exState != exNoJsState) {
                            indexReg = getExceptionHandler(f!!, exState != exCatchState)
                            val closeError = closeOpenIterators(cx, f, indexReg, exState == exNoJsState, throwable)
                            if (closeError != null) {
                                // The error replaces the return, and a catch in this frame can see it.
                                throwable = closeError
                                exState = exCatchState
                                continue
                            }
                            if (indexReg >= 0) {
                                frame = f
                                continue@stateLoop
                            }
                        } else {
                            closeOpenIterators(cx, f!!, -1, true)
                        }
                        exitFrame(cx, f!!, throwable)
                        f = f.parentFrame
                        if (f == null) break
                    }
                    break@stateLoop
                }

                cx.lastInterpreterFrame = if (frame.parentFrame == null) frame.previousInterpreterFrame else frame.parentFrame
                if (throwable != null) throw throwable as Throwable
                return if (interpreterResult !== DBL_MRK) interpreterResult else ScriptRuntime.wrapNumber(interpreterResultDbl)
            } finally {
                cx.lastInterpreterFrame = oldFrame
                cx.currentRealm = oldRealm
                cx.interpreterInvocationDepth--
            }
        }

        private fun interpretFunction(cx: Context, frame: CallFrame, tble: Any?, genState: GeneratorState?, iReg: Int, state: InterpreterState): NewState {
            val instructionCounting = state.instructionCounting
            state.stackTop = frame.savedStackTop
            state.indexReg = iReg
            state.stringReg = null
            state.bigIntReg = null
            try {
                val iCode = frame.idata.itsICode
                state.generatorState = genState
                state.throwable = tble
                cx.lastInterpreterFrame = frame
                loop@ while (true) {
                    var nextState: NewState?
                    do {
                        val op = iCode[frame.pc++].toInt()
                        nextState = execute(cx, frame, state, op)
                    } while (nextState == null)
                    // These three are single instances, so they are compared by identity. Writing
                    // `when (nextState) { NewState.BreakLoop -> ... }` instead would call
                    // `equals` on every branch instruction the engine runs.
                    when {
                        nextState === NewState.BreakJumplessRun -> {
                            if (instructionCounting) addInstructionCount(cx, frame, 2)
                            val offset = getShort(iCode, frame.pc)
                            if (offset != 0) frame.pc += offset - 1 else frame.pc = frame.idata.longJumps!![frame.pc]!!
                            if (instructionCounting) frame.pcPrevBranch = frame.pc
                        }
                        nextState === NewState.BreakLoop -> break@loop
                        nextState === NewState.BreakWithoutExtension -> return NewState.ThrowableResult(frame, state.throwable)
                        else -> return nextState
                    }
                }
                exitFrame(cx, frame, null)
                val parent = frame.parentFrame
                if (parent != null) {
                    var newFrame = parent
                    if (newFrame.frozen) newFrame = newFrame.cloneFrozen()
                    var result = frame.result
                    val binding = frame.thisBinding
                    if (binding != null && frame.fnOrScript.descriptor!!.isDerivedConstructor) {
                        // What a derived constructor returns is checked once its frame is gone,
                        // so a TypeError from the check is thrown where `new` was, and no catch
                        // in the constructor sees it.
                        try {
                            result = cx.withRealm(newFrame.realm) {
                                ClassRuntime.derivedConstructResult(if (result === DBL_MRK) ScriptRuntime.wrapNumber(frame.resultDbl) else result, binding)
                            }
                        } catch (ex: Throwable) {
                            newFrame.savedCallOp = 0
                            return NewState.ThrowableResult(newFrame, ex)
                        }
                    }
                    setCallResult(newFrame, result, frame.resultDbl)
                    state.nextFrame = newFrame
                    return NewState.ContinueInNextFrame
                }
                return NewState.StateBreakResult(frame)
            } catch (ex: Throwable) {
                if (state.throwable != null) throw IllegalStateException(ex)
                state.throwable = ex
            }
            return NewState.ThrowableResult(frame, state.throwable)
        }

        /**
         * Runs one instruction. Null means go on to the next one.
         *
         * The first compiler of HotSpot gives up on a method that needs too many registers, and then
         * the JVM interprets this interpreter until the second compiler is done (#386). So a body
         * here is short, and other work has a method of its own. `InterpreterMethodSizeTest` checks it.
         */
        private fun execute(cx: Context, frame: CallFrame, state: InterpreterState, op: Int): NewState? {
            val stack = frame.stack
            val sDbl = frame.sDbl
            when (op) {
                Token.GE, Token.LE, Token.GT, Token.LT -> {
                    doCompare(frame, state, op)
                    return null
                }
                Token.EQ -> {
                    stack[state.stackTop - 1] = doEquals(state, stack, sDbl)
                    return null
                }
                Token.NE -> {
                    stack[state.stackTop - 1] = !doEquals(state, stack, sDbl)
                    return null
                }
                Token.SHEQ -> {
                    stack[state.stackTop - 1] = doShallowEquals(state, stack, sDbl)
                    return null
                }
                Token.SHNE -> {
                    stack[state.stackTop - 1] = !doShallowEquals(state, stack, sDbl)
                    return null
                }
                Token.IFNE -> {
                    if (stackBoolean(frame, state.stackTop--)) {
                        frame.pc += 2
                        return null
                    }
                    return NewState.BreakJumplessRun
                }
                Token.IFEQ -> {
                    if (!stackBoolean(frame, state.stackTop--)) {
                        frame.pc += 2
                        return null
                    }
                    return NewState.BreakJumplessRun
                }
                Icode_IFEQ_POP -> {
                    if (!stackBoolean(frame, state.stackTop--)) {
                        frame.pc += 2
                        return null
                    }
                    stack[state.stackTop--] = null
                    return NewState.BreakJumplessRun
                }
                Icode_IF_NULL_UNDEF -> {
                    val v = stack[state.stackTop]
                    --state.stackTop
                    if (v != null && !Undefined.isUndefined(v)) {
                        frame.pc += 2
                        return null
                    }
                    return NewState.BreakJumplessRun
                }
                Icode_IF_NOT_NULL_UNDEF -> {
                    val v = stack[state.stackTop]
                    --state.stackTop
                    if (v == null || Undefined.isUndefined(v)) {
                        frame.pc += 2
                        return null
                    }
                    return NewState.BreakJumplessRun
                }
                Token.GOTO -> return NewState.BreakJumplessRun
                Icode_POP -> {
                    stack[state.stackTop] = null
                    state.stackTop--
                    return null
                }
                Icode_POP_RESULT -> {
                    frame.result = stack[state.stackTop]
                    frame.resultDbl = sDbl[state.stackTop]
                    stack[state.stackTop] = null
                    --state.stackTop
                    return null
                }
                Icode_DUP -> {
                    stack[state.stackTop + 1] = stack[state.stackTop]
                    sDbl[state.stackTop + 1] = sDbl[state.stackTop]
                    state.stackTop++
                    return null
                }
                Icode_DUP2 -> {
                    if (stack[state.stackTop] is Scriptable) convertSharedKey(stack, state.stackTop)
                    stack[state.stackTop + 1] = stack[state.stackTop - 1]
                    sDbl[state.stackTop + 1] = sDbl[state.stackTop - 1]
                    stack[state.stackTop + 2] = stack[state.stackTop]
                    sDbl[state.stackTop + 2] = sDbl[state.stackTop]
                    state.stackTop += 2
                    return null
                }
                Icode_SWAP -> {
                    val o = stack[state.stackTop]
                    stack[state.stackTop] = stack[state.stackTop - 1]
                    stack[state.stackTop - 1] = o
                    val d = sDbl[state.stackTop]
                    sDbl[state.stackTop] = sDbl[state.stackTop - 1]
                    sDbl[state.stackTop - 1] = d
                    return null
                }
                Token.RETURN -> {
                    frame.result = stack[state.stackTop]
                    frame.resultDbl = sDbl[state.stackTop]
                    --state.stackTop
                    return NewState.BreakLoop
                }
                Token.RETURN_RESULT -> return NewState.BreakLoop
                Icode_RETUNDEF -> {
                    frame.result = undefined
                    return NewState.BreakLoop
                }
                Token.BITNOT -> {
                    val result = ScriptRuntime.bitwiseNOT(stackNumeric(frame, state.stackTop))
                    putNumber(stack, sDbl, state.stackTop, result)
                    return null
                }
                Token.BITAND, Token.BITOR, Token.BITXOR, Token.LSH, Token.RSH -> {
                    doBitwise(frame, state, op)
                    return null
                }
                Token.URSH -> {
                    doUnsignedShift(frame, state)
                    return null
                }
                Token.POS -> {
                    val rDbl = stackDouble(frame, state.stackTop)
                    stack[state.stackTop] = DBL_MRK
                    sDbl[state.stackTop] = rDbl
                    return null
                }
                Token.NEG -> {
                    putNumber(stack, sDbl, state.stackTop, ScriptRuntime.negate(stackNumeric(frame, state.stackTop)))
                    return null
                }
                Token.ADD -> {
                    doAdd(cx, frame, state)
                    return null
                }
                Token.SUB, Token.MUL, Token.DIV, Token.MOD, Token.EXP -> {
                    doArithmetic(frame, state, op)
                    return null
                }
                Token.NOT -> {
                    stack[state.stackTop] = !stackBoolean(frame, state.stackTop)
                    return null
                }
                Token.BINDNAME -> {
                    stack[++state.stackTop] = ScriptRuntime.bind(cx, frame.scope!!, state.stringReg!!)
                    return null
                }
                Token.STRICT_SETNAME, Token.SETNAME -> {
                    doSetName(cx, frame, state, op)
                    return null
                }
                Token.GETPROP -> {
                    doGetProperty(cx, frame, state)
                    return null
                }
                Token.SETPROP -> {
                    doSetProperty(cx, frame, state)
                    return null
                }
                Token.GETELEM -> {
                    doGetElement(cx, frame, state)
                    return null
                }
                Token.SETELEM -> {
                    doSetElement(cx, frame, state)
                    return null
                }
                Token.LOCAL_LOAD -> {
                    ++state.stackTop
                    state.indexReg += frame.idata.itsMaxVars
                    stack[state.stackTop] = stack[state.indexReg]
                    sDbl[state.stackTop] = sDbl[state.indexReg]
                    return null
                }
                Icode_LOCAL_CLEAR -> {
                    state.indexReg += frame.idata.itsMaxVars
                    stack[state.indexReg] = null
                    return null
                }
                Icode_NAME_AND_THIS -> {
                    stack[++state.stackTop] = ScriptRuntime.getNameAndThis(state.stringReg!!, cx, frame.scope!!)
                    return null
                }
                Icode_PROP_AND_THIS -> {
                    doPropertyAndThis(cx, frame, state)
                    return null
                }
                Icode_ELEM_AND_THIS, Icode_ELEM_AND_THIS_OPTIONAL -> {
                    doElementAndThis(cx, frame, state, op)
                    return null
                }
                Icode_CALLSPECIAL, Icode_CALLSPECIAL_OPTIONAL -> {
                    doCallSpecial(cx, frame, state, op)
                    return null
                }
                Token.CALL, Icode_CALL_ON_SUPER, Icode_TAIL_CALL, Token.REF_CALL -> return doCall(cx, frame, state, op)
                Token.NEW -> return doNew(cx, frame, state, op)
                Token.TYPEOF -> {
                    var lhs = stack[state.stackTop]
                    if (lhs === DBL_MRK) lhs = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    stack[state.stackTop] = ScriptRuntime.typeOf(lhs)
                    return null
                }
                Token.STRING -> {
                    stack[++state.stackTop] = state.stringReg
                    return null
                }
                Icode_SHORTNUMBER -> {
                    ++state.stackTop
                    stack[state.stackTop] = DBL_MRK
                    sDbl[state.stackTop] = getShort(frame.idata.itsICode, frame.pc).toDouble()
                    frame.pc += 2
                    return null
                }
                Icode_INTNUMBER -> {
                    ++state.stackTop
                    stack[state.stackTop] = DBL_MRK
                    sDbl[state.stackTop] = getInt(frame.idata.itsICode, frame.pc).toDouble()
                    frame.pc += 4
                    return null
                }
                Token.NUMBER -> {
                    ++state.stackTop
                    stack[state.stackTop] = DBL_MRK
                    sDbl[state.stackTop] = frame.idata.itsDoubleTable!![state.indexReg]
                    return null
                }
                Token.NAME -> {
                    stack[++state.stackTop] = ScriptRuntime.name(cx, frame.scope!!, state.stringReg!!)
                    return null
                }
                Icode_SETVAR1, Token.SETVAR -> {
                    if (op == Icode_SETVAR1) state.indexReg = frame.idata.itsICode[frame.pc++].toInt()
                    val varAttributes = frame.varSource.stackAttributes
                    if (frame.varSource.stack[state.indexReg] === UniqueTag.UNINITIALIZED) throw uninitializedVarError(frame, state.indexReg)
                    if ((varAttributes[state.indexReg].toInt() and ScriptableObject.READONLY) == 0) {
                        frame.varSource.stack[state.indexReg] = stack[state.stackTop]
                        frame.varSource.sDbl[state.indexReg] = sDbl[state.stackTop]
                    } else {
                        throw constVarAssignError(frame, state.indexReg)
                    }
                    return null
                }
                Icode_GETVAR1, Token.GETVAR -> {
                    if (op == Icode_GETVAR1) state.indexReg = frame.idata.itsICode[frame.pc++].toInt()
                    val value = frame.varSource.stack[state.indexReg]
                    if (value === UniqueTag.UNINITIALIZED) throw uninitializedVarError(frame, state.indexReg)
                    ++state.stackTop
                    stack[state.stackTop] = value
                    sDbl[state.stackTop] = frame.varSource.sDbl[state.indexReg]
                    return null
                }
                Icode_VAR_INC_DEC -> {
                    doVarIncDec(frame, state)
                    return null
                }
                Icode_ZERO -> {
                    stack[++state.stackTop] = 0
                    return null
                }
                Icode_ONE -> {
                    stack[++state.stackTop] = 1
                    return null
                }
                Token.NULL -> {
                    stack[++state.stackTop] = null
                    return null
                }
                Token.THIS -> {
                    stack[++state.stackTop] = thisOf(frame)
                    return null
                }
                Token.THISFN -> {
                    stack[++state.stackTop] = frame.fnOrScript
                    return null
                }
                Token.FALSE -> {
                    stack[++state.stackTop] = false
                    return null
                }
                Token.TRUE -> {
                    stack[++state.stackTop] = true
                    return null
                }
                Icode_UNDEF -> {
                    stack[++state.stackTop] = undefined
                    return null
                }
                Icode_LOCAL_STORE -> {
                    val local = state.indexReg + frame.idata.itsMaxVars
                    stack[local] = stack[state.stackTop]
                    sDbl[local] = sDbl[state.stackTop]
                    return null
                }
                Icode_DEBUGGER -> return null
                Icode_LINE -> {
                    frame.pcSourceLineStart = frame.pc
                    frame.pc += 2
                    return null
                }
                Icode.Icode_LINE4 -> {
                    frame.pcSourceLineStart = frame.pc
                    frame.pc += 4
                    return null
                }
                Icode_REG_IND_C0, Icode_REG_IND_C1, Icode_REG_IND_C2, Icode_REG_IND_C3, Icode_REG_IND_C4, Icode_REG_IND_C5 -> {
                    state.indexReg = Icode_REG_IND_C0 - op
                    return null
                }
                Icode_REG_IND1 -> {
                    state.indexReg = 0xFF and frame.idata.itsICode[frame.pc].toInt()
                    ++frame.pc
                    return null
                }
                Icode_REG_IND2 -> {
                    state.indexReg = getIndex(frame.idata.itsICode, frame.pc)
                    frame.pc += 2
                    return null
                }
                Icode_REG_IND4 -> {
                    state.indexReg = getInt(frame.idata.itsICode, frame.pc)
                    frame.pc += 4
                    return null
                }
                Icode_REG_STR_C0, Icode_REG_STR_C1, Icode_REG_STR_C2, Icode_REG_STR_C3 -> {
                    state.stringReg = frame.idata.itsStringTable[Icode_REG_STR_C0 - op]
                    return null
                }
                Icode_REG_STR1 -> {
                    state.stringReg = frame.idata.itsStringTable[0xFF and frame.idata.itsICode[frame.pc].toInt()]
                    ++frame.pc
                    return null
                }
                Icode_REG_STR2 -> {
                    state.stringReg = frame.idata.itsStringTable[getIndex(frame.idata.itsICode, frame.pc)]
                    frame.pc += 2
                    return null
                }
                Icode_REG_STR4 -> {
                    state.stringReg = frame.idata.itsStringTable[getInt(frame.idata.itsICode, frame.pc)]
                    frame.pc += 4
                    return null
                }
                Icode_GENERATOR, Icode_AWAIT, Icode.Icode_AWAIT_SETTLED, Token.YIELD, Icode_YIELD_STAR, Icode_GENERATOR_END, Icode_GENERATOR_RETURN,
                Icode_GENERATOR_RETURN_RESULT, Token.RETHROW, Token.THROW, Icode_GOSUB, Icode_STARTSUB, Icode_RETSUB, Icode_PARAMETER_VALUE,
                Icode_INITIALIZE_PARAMETER, Icode_NEW_TARGET, Icode_ENUM_CLOSE, Icode_DESTRUCTURE, Icode_ENTER_FUNCTION_BODY, Token.ENTERWITH,
                Token.LEAVEWITH, Token.CATCH_SCOPE, Token.ENUM_INIT_KEYS, Token.ENUM_INIT_VALUES, Token.ENUM_INIT_ARRAY,
                Token.ENUM_INIT_VALUES_IN_ORDER, Token.ENUM_NEXT, Token.ENUM_ID, Icode_SCOPE_LOAD, Icode_SCOPE_SAVE, Icode_CLOSURE_STMT,
                Icode_INIT_BLOCK_FUNCTION, Icode_RESULT_SAVE, Icode_RESULT_RESTORE, Icode_ANNEX_B_COPY, Icode_CREATE_ITERATION_SCOPE ->
                    return executeFlow(cx, frame, state, op)
                Token.IN, Token.INSTANCEOF, Token.STRING_CONCAT, Icode_SETCONST, Token.DELPROP, Icode_DELNAME, Icode_DELPROP_SUPER,
                Token.GETPROPNOWARN, Token.GETPROP_SUPER, Token.GETPROPNOWARN_SUPER, Token.SETPROP_SUPER, Icode_PROP_INC_DEC, Token.GETELEM_SUPER,
                Token.SETELEM_SUPER, Icode_ELEM_INC_DEC, Token.GET_REF, Token.SET_REF, Token.DEL_REF, Icode_REF_INC_DEC, Icode_OPTIONAL_CALL_LOOKUP,
                Icode_NAME_AND_THIS_OPTIONAL, Icode_PROP_AND_THIS_OPTIONAL, Icode_VALUE_AND_THIS, Icode_VALUE_AND_THIS_OPTIONAL, Icode_TYPEOFNAME,
                Icode_NAME_INC_DEC, Icode_SETCONSTVAR1, Icode_SETCONSTVAR, Token.SUPER, Token.REF_SPECIAL, Token.REF_MEMBER, Token.REF_NS_MEMBER,
                Token.REF_NAME, Token.REF_NS_NAME, Icode_ENTERDQ, Icode_LEAVEDQ, Token.DEFAULTNAMESPACE, Token.ESCXMLATTR, Token.ESCXMLTEXT,
                Icode_INITCONST, Icode.Icode_INIT_LEXICAL, Icode.Icode_RESET_LEXICAL, Icode.Icode_INIT_LEXICAL_VAR, Icode.Icode_RESET_LEXICAL_VAR,
                Icode_INITCONSTVAR, Icode.Icode_SUPER_PROP_AND_THIS, Icode.Icode_SUPER_ELEM_AND_THIS, Icode.Icode_SUPER_PROP_INC_DEC,
                Icode.Icode_SUPER_ELEM_INC_DEC ->
                    return executeAccess(cx, frame, state, op)
                Token.BIGINT, Icode_CLASS_BEGIN, Icode.Icode_CLASS_PRIVATE_NAMES, Icode_CLASS_CTOR, Icode_CLASS_ELEMENT, Icode_CLASS_END,
                Icode_SUPER_CTOR, Icode_SUPER_CALL, Icode_SUPER_CALL_SPREAD, Icode_CALL_SPREAD, Icode_NEW_SPREAD, Icode_SPREAD, Icode_CLOSURE_EXPR,
                Icode_METHOD_EXPR, Icode.Icode_DYNAMIC_IMPORT, Token.REGEXP, Icode_TEMPLATE_LITERAL_CALLSITE, Icode_LITERAL_NEW_OBJECT,
                Icode_LITERAL_NEW_ARRAY, Icode_LITERAL_SET, Icode_LITERAL_GETTER, Icode_LITERAL_SETTER, Icode.Icode_LITERAL_PROTO,
                Icode_LITERAL_KEY_SET, Token.OBJECTLIT, Token.ARRAYLIT, Icode_SPARE_ARRAYLIT, Icode_REG_BIGINT_C0, Icode_REG_BIGINT_C1,
                Icode_REG_BIGINT_C2, Icode_REG_BIGINT_C3, Icode_REG_BIGINT1, Icode_REG_BIGINT2, Icode_REG_BIGINT4 ->
                    return executeMake(cx, frame, state, op)
                else -> throw Kit.codeBug("Unknown icode $op")
            }
        }

        private fun doCompare(frame: CallFrame, state: InterpreterState, op: Int) {
            val stack = frame.stack
            val sDbl = frame.sDbl
            val rhs = stack[state.stackTop]
            val lhs = stack[--state.stackTop]
            val valBln: Boolean
            if (lhs === DBL_MRK && rhs === DBL_MRK) {
                valBln = ScriptRuntime.compareTo(sDbl[state.stackTop], sDbl[state.stackTop + 1], op)
            } else if (rhs === DBL_MRK) {
                valBln = ScriptRuntime.compareNumeric(stackNumeric(frame, state.stackTop), sDbl[state.stackTop + 1], op)
            } else if (lhs === DBL_MRK) {
                valBln = ScriptRuntime.compareNumeric(sDbl[state.stackTop], ScriptRuntime.toNumeric(rhs), op)
            } else {
                valBln = ScriptRuntime.compare(lhs, rhs, op)
            }
            stack[state.stackTop] = valBln
        }

        private fun doBitwise(frame: CallFrame, state: InterpreterState, op: Int) {
            val stack = frame.stack
            val sDbl = frame.sDbl
            if (stack[state.stackTop] === DBL_MRK && stack[state.stackTop - 1] === DBL_MRK) {
                val lValue = sDbl[state.stackTop - 1]
                val rValue = sDbl[state.stackTop]
                state.stackTop--
                val result = when (op) {
                    Token.BITAND -> ScriptRuntime.bitwiseAND(lValue, rValue)
                    Token.BITOR -> ScriptRuntime.bitwiseOR(lValue, rValue)
                    Token.BITXOR -> ScriptRuntime.bitwiseXOR(lValue, rValue)
                    Token.LSH -> ScriptRuntime.leftShift(lValue, rValue)
                    else -> ScriptRuntime.signedRightShift(lValue, rValue)
                }
                stack[state.stackTop] = DBL_MRK
                sDbl[state.stackTop] = result
                return
            }
            val lValue = stackNumeric(frame, state.stackTop - 1)
            val rValue = stackNumeric(frame, state.stackTop)
            state.stackTop--
            val result = when (op) {
                Token.BITAND -> ScriptRuntime.bitwiseAND(lValue, rValue)
                Token.BITOR -> ScriptRuntime.bitwiseOR(lValue, rValue)
                Token.BITXOR -> ScriptRuntime.bitwiseXOR(lValue, rValue)
                Token.LSH -> ScriptRuntime.leftShift(lValue, rValue)
                else -> ScriptRuntime.signedRightShift(lValue, rValue)
            }
            putNumber(stack, sDbl, state.stackTop, result)
        }

        private fun doArithmetic(frame: CallFrame, state: InterpreterState, op: Int) {
            val stack = frame.stack
            val sDbl = frame.sDbl
            if (stack[state.stackTop] === DBL_MRK && stack[state.stackTop - 1] === DBL_MRK) {
                val lNum = sDbl[state.stackTop - 1]
                val rNum = sDbl[state.stackTop]
                state.stackTop--
                val result = when (op) {
                    Token.SUB -> lNum - rNum
                    Token.MUL -> lNum * rNum
                    Token.DIV -> lNum / rNum
                    Token.MOD -> lNum.rem(rNum)
                    else -> ArmPow.pow(lNum, rNum)
                }
                stack[state.stackTop] = DBL_MRK
                sDbl[state.stackTop] = result
                return
            }
            val lNum = stackNumeric(frame, state.stackTop - 1)
            val rNum = stackNumeric(frame, state.stackTop)
            --state.stackTop
            val result = when (op) {
                Token.SUB -> ScriptRuntime.subtract(lNum, rNum)
                Token.MUL -> ScriptRuntime.multiply(lNum, rNum)
                Token.DIV -> ScriptRuntime.divide(lNum, rNum)
                Token.MOD -> ScriptRuntime.remainder(lNum, rNum)
                else -> ScriptRuntime.exponentiate(lNum, rNum)
            }
            putNumber(stack, sDbl, state.stackTop, result)
        }

        private fun doSetName(cx: Context, frame: CallFrame, state: InterpreterState, op: Int) {
            val stack = frame.stack
            val sDbl = frame.sDbl
            var rhs = stack[state.stackTop]
            if (rhs === DBL_MRK) rhs = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
            val lhs = stack[state.stackTop - 1] as Scriptable?
            stack[state.stackTop - 1] =
                if (op == Token.SETNAME) ScriptRuntime.setName(lhs, rhs, cx, frame.scope!!, state.stringReg!!)
                else ScriptRuntime.strictSetName(lhs, rhs, cx, frame.scope!!, state.stringReg!!)
            --state.stackTop
        }

        private fun doGetProperty(cx: Context, frame: CallFrame, state: InterpreterState) {
            val stack = frame.stack
            val sDbl = frame.sDbl
            var lhs = stack[state.stackTop]
            if (lhs === DBL_MRK) lhs = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
            stack[state.stackTop] = ScriptRuntime.getObjectProp(lhs, state.stringReg!!, cx, frame.scope!!)
        }

        private fun doSetProperty(cx: Context, frame: CallFrame, state: InterpreterState) {
            val stack = frame.stack
            val sDbl = frame.sDbl
            var rhs = stack[state.stackTop]
            if (rhs === DBL_MRK) rhs = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
            var lhs = stack[state.stackTop - 1]
            if (lhs === DBL_MRK) lhs = ScriptRuntime.wrapNumber(sDbl[state.stackTop - 1])
            stack[--state.stackTop] = ScriptRuntime.setObjectProp(lhs, state.stringReg!!, rhs, cx, frame.scope!!)
        }

        private fun doGetElement(cx: Context, frame: CallFrame, state: InterpreterState) {
            val stack = frame.stack
            val sDbl = frame.sDbl
            var lhs = stack[--state.stackTop]
            if (lhs === DBL_MRK) lhs = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
            val id = stack[state.stackTop + 1]
            stack[state.stackTop] =
                if (id !== DBL_MRK) ScriptRuntime.getObjectElem(lhs, id, cx, frame.scope!!)
                else ScriptRuntime.getObjectIndex(lhs, sDbl[state.stackTop + 1], cx, frame.scope!!)
        }

        private fun doSetElement(cx: Context, frame: CallFrame, state: InterpreterState) {
            val stack = frame.stack
            val sDbl = frame.sDbl
            var rhs = stack[state.stackTop]
            if (rhs === DBL_MRK) rhs = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
            state.stackTop -= 2
            var lhs = stack[state.stackTop]
            if (lhs === DBL_MRK) lhs = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
            val id = stack[state.stackTop + 1]
            stack[state.stackTop] =
                if (id !== DBL_MRK) ScriptRuntime.setObjectElem(lhs, id, rhs, cx, frame.scope!!)
                else ScriptRuntime.setObjectIndex(lhs, sDbl[state.stackTop + 1], rhs, cx, frame.scope!!)
        }

        private fun doPropertyAndThis(cx: Context, frame: CallFrame, state: InterpreterState) {
            val stack = frame.stack
            val sDbl = frame.sDbl
            var obj = stack[state.stackTop]
            if (obj === DBL_MRK) obj = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
            stack[state.stackTop] = ScriptRuntime.getPropAndThis(obj, state.stringReg!!, cx, frame.scope!!)
        }

        private fun doElementAndThis(cx: Context, frame: CallFrame, state: InterpreterState, op: Int) {
            val stack = frame.stack
            val sDbl = frame.sDbl
            var obj = stack[state.stackTop - 1]
            if (obj === DBL_MRK) obj = ScriptRuntime.wrapNumber(sDbl[state.stackTop - 1])
            var id = stack[state.stackTop]
            if (id === DBL_MRK) id = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
            stack[--state.stackTop] =
                if (op == Icode_ELEM_AND_THIS) ScriptRuntime.getElemAndThis(obj, id, cx, frame.scope!!)
                else ScriptRuntime.getElemAndThisOptional(obj, id, cx, frame.scope!!)
        }

        /** Instructions that suspend, throw, enter or leave a scope, or run once for a loop or a function. */
        private fun executeFlow(cx: Context, frame: CallFrame, state: InterpreterState, op: Int): NewState? {
            val stack = frame.stack
            val sDbl = frame.sDbl
            when (op) {
                Icode_GENERATOR -> {
                    if (!frame.frozen) {
                        // Calls in parameter initializers may have saved an intermediate stack.
                        // The first resume starts with the stack at the generator's creation point.
                        frame.savedStackTop = state.stackTop
                        generatorCreate(cx, frame)
                        return NewState.BreakLoop
                    }
                    val obj = thawGenerator(frame, state, state.generatorState!!, op)
                    if (obj !== Scriptable.NOT_FOUND) {
                        state.throwable = obj
                        return NewState.BreakWithoutExtension
                    }
                    return null
                }
                Icode_AWAIT, Icode.Icode_AWAIT_SETTLED -> {
                    // Suspends like a yield, which an async function never has.
                    if (!frame.frozen) return NewState.YieldResult(freezeGenerator(cx, frame, state, state.generatorState!!, op))
                    val obj = thawGenerator(frame, state, state.generatorState!!, op)
                    if (obj !== Scriptable.NOT_FOUND) {
                        state.throwable = obj
                        return NewState.BreakWithoutExtension
                    }
                    return null
                }
                Token.YIELD, Icode_YIELD_STAR -> {
                    if (!frame.frozen) {
                        return NewState.YieldResult(freezeGenerator(cx, frame, state, state.generatorState!!, op))
                    }
                    val obj = thawGenerator(frame, state, state.generatorState!!, op)
                    if (obj !== Scriptable.NOT_FOUND) {
                        state.throwable = obj
                        return NewState.BreakWithoutExtension
                    }
                    return null
                }
                Icode_GENERATOR_END -> {
                    frame.frozen = true
                    if (frame.fnOrScript.descriptor!!.isAsync) {
                        state.generatorState!!.completed = true
                        state.generatorState!!.completionValue = Undefined.instance
                        return NewState.BreakLoop
                    }
                    val sourceLine = lineOperand(frame, frame.pc)
                    state.generatorState!!.returnedException =
                        JavaScriptException(NativeIterator.getStopIterationObject(frame.scope!!), frame.fnOrScript.descriptor!!.sourceName, sourceLine)
                    return NewState.BreakLoop
                }
                Icode_GENERATOR_RETURN, Icode_GENERATOR_RETURN_RESULT -> {
                    frame.frozen = true
                    // GENERATOR_RETURN_RESULT ends with the value its return stored before the
                    // finally blocks ran.
                    if (op == Icode_GENERATOR_RETURN) {
                        frame.result = stack[state.stackTop]
                        frame.resultDbl = sDbl[state.stackTop--]
                    }
                    if (frame.fnOrScript.descriptor!!.isAsync) {
                        state.generatorState!!.completed = true
                        state.generatorState!!.completionValue = if (frame.result === DBL_MRK) ScriptRuntime.wrapNumber(frame.resultDbl) else frame.result
                        return NewState.BreakLoop
                    }
                    val si = NativeIterator.StopIteration(if (frame.result === DBL_MRK) frame.resultDbl else frame.result)
                    val sourceLine = lineOperand(frame, frame.pc)
                    state.generatorState!!.returnedException = JavaScriptException(si, frame.fnOrScript.descriptor!!.sourceName, sourceLine)
                    return NewState.BreakLoop
                }
                Token.RETHROW -> {
                    state.indexReg += frame.idata.itsMaxVars
                    state.throwable = stack[state.indexReg]
                    return NewState.BreakWithoutExtension
                }
                Token.THROW -> {
                    var value = stack[state.stackTop]
                    if (value === DBL_MRK) value = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    val sourceLine = lineOperand(frame, frame.pc)
                    state.throwable = JavaScriptException(value, frame.fnOrScript.descriptor!!.sourceName, sourceLine)
                    --state.stackTop
                    return NewState.BreakWithoutExtension
                }
                Icode_GOSUB -> {
                    ++state.stackTop
                    stack[state.stackTop] = DBL_MRK
                    sDbl[state.stackTop] = (frame.pc + 2).toDouble()
                    return NewState.BreakJumplessRun
                }
                Icode_STARTSUB -> {
                    if (state.stackTop == frame.emptyStackTop + 1) {
                        // Entered from GOSUB: keep the return address in the finally's local,
                        // with the result pending then.
                        state.indexReg += frame.idata.itsMaxVars
                        stack[state.indexReg] = FinallyReturn(sDbl[state.stackTop].toInt(), frame.result, frame.resultDbl)
                        stack[state.stackTop] = null
                        --state.stackTop
                    } else if (state.stackTop != frame.emptyStackTop) {
                        throw Kit.codeBug()
                    }
                    return null
                }
                Icode_RETSUB -> {
                    if (state.instructionCounting) addInstructionCount(cx, frame, 0)
                    state.indexReg += frame.idata.itsMaxVars
                    val value = stack[state.indexReg]
                    if (value !is FinallyReturn) {
                        // A pending throwable rather than a return address: keep unwinding.
                        state.throwable = value
                        return NewState.BreakWithoutExtension
                    }
                    frame.result = value.result
                    frame.resultDbl = value.resultDbl
                    frame.pc = value.pc
                    if (state.instructionCounting) frame.pcPrevBranch = frame.pc
                    return null
                }
                Icode_PARAMETER_VALUE -> {
                    stack[++state.stackTop] = (frame.scope as NativeCall).parameterValue(state.indexReg)
                    return null
                }
                Icode_INITIALIZE_PARAMETER -> {
                    var value = stack[state.stackTop]
                    if (value === DBL_MRK) value = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    (stack[state.stackTop - 1] as NativeCall).initializeParameter(state.stringReg!!, value)
                    stack[--state.stackTop] = value
                    return null
                }
                Icode_NEW_TARGET -> {
                    stack[++state.stackTop] = frame.newTarget ?: Undefined.instance
                    return null
                }
                Icode_ENUM_CLOSE -> {
                    // A break, continue or return out of a for-of loop (ECMAScript 2015, 13.7.5.13).
                    state.indexReg += frame.idata.itsMaxVars
                    val record = ScriptRuntime.enumIterator(stack[state.indexReg])!!
                    forget(frame, record)
                    record.close(cx, frame.scope!!, quiet = false)
                    return null
                }
                Icode_DESTRUCTURE -> {
                    val iCode = frame.idata.itsICode
                    val step = iCode[frame.pc].toInt() and 0xFF
                    val operands = getIndex(iCode, frame.pc + 1)
                    val first = state.stackTop - operands + 1
                    for (i in first..state.stackTop) if (stack[i] === DBL_MRK) stack[i] = ScriptRuntime.wrapNumber(sDbl[i])
                    stack[first] = destructure(cx, frame, step, stack, first, operands, frame.pc - 1)
                    state.stackTop = first
                    frame.pc += 3
                    return null
                }
                Icode_ENTER_FUNCTION_BODY -> {
                    val parameters = frame.scope as NativeCall
                    val body = parameters.enterBody()
                    frame.scope = body
                    if (body !== parameters) {
                        body.parentActivationCall = parameters.parentActivationCall
                        parameters.parentActivationCall = null
                        cx.currentActivationCall = body
                    }
                    val desc = frame.fnOrScript.descriptor!!
                    for (i in 0 until desc.functionCount) {
                        if (desc.getFunction(i).functionType == FunctionNode.FUNCTION_STATEMENT) {
                            initFunction(cx, body, desc, i)
                        }
                    }
                    return null
                }
                Token.ENTERWITH -> {
                    var lhs = stack[state.stackTop]
                    if (lhs === DBL_MRK) lhs = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    frame.scope = if (frame.pc - 1 in frame.idata.lexicalScopePcs) {
                        NativeWith.create(frame.scope, lhs as Scriptable, false)
                    } else ScriptRuntime.enterWith(lhs, cx, frame.scope!!)
                    state.stackTop--
                    return null
                }
                Token.LEAVEWITH -> {
                    frame.scope = ScriptRuntime.leaveWith(frame.scope!!)
                    return null
                }
                Token.CATCH_SCOPE -> {
                    --state.stackTop
                    state.indexReg += frame.idata.itsMaxVars
                    val afterFirstScope = frame.idata.itsICode[frame.pc].toInt() != 0
                    val caughtException = stack[state.stackTop + 1] as Throwable
                    val lastCatchScope = if (!afterFirstScope) null else stack[state.indexReg] as Scriptable?
                    stack[state.indexReg] = ScriptRuntime.newCatchScope(caughtException, lastCatchScope, state.stringReg, cx, frame.scope!!)
                    ++frame.pc
                    return null
                }
                Token.ENUM_INIT_KEYS, Token.ENUM_INIT_VALUES, Token.ENUM_INIT_ARRAY, Token.ENUM_INIT_VALUES_IN_ORDER -> {
                    var lhs = stack[state.stackTop]
                    if (lhs === DBL_MRK) lhs = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    state.indexReg += frame.idata.itsMaxVars
                    val enumType = when (op) {
                        Token.ENUM_INIT_KEYS -> ScriptRuntime.ENUMERATE_KEYS
                        Token.ENUM_INIT_VALUES -> ScriptRuntime.ENUMERATE_VALUES
                        Token.ENUM_INIT_VALUES_IN_ORDER -> ScriptRuntime.ENUMERATE_VALUES_IN_ORDER
                        else -> ScriptRuntime.ENUMERATE_ARRAY
                    }
                    stack[state.indexReg] = if (op == Token.ENUM_INIT_VALUES_IN_ORDER) openForOf(cx, frame, lhs) else ScriptRuntime.enumInit(lhs, cx, frame.scope!!, enumType)
                    --state.stackTop
                    return null
                }
                Token.ENUM_NEXT, Token.ENUM_ID -> {
                    state.indexReg += frame.idata.itsMaxVars
                    val v = stack[state.indexReg]
                    stack[++state.stackTop] = if (op == Token.ENUM_NEXT) enumNext(cx, frame, v) else ScriptRuntime.enumId(v, cx)
                    return null
                }
                Icode_SCOPE_LOAD -> {
                    state.indexReg += frame.idata.itsMaxVars
                    frame.scope = stack[state.indexReg] as Scriptable
                    return null
                }
                Icode_SCOPE_SAVE -> {
                    state.indexReg += frame.idata.itsMaxVars
                    stack[state.indexReg] = frame.scope
                    return null
                }
                Icode_CLOSURE_STMT -> {
                    initFunction(cx, frame.scope!!, frame.fnOrScript.descriptor!!, state.indexReg)
                    return null
                }
                Icode_INIT_BLOCK_FUNCTION -> {
                    val function = createClosure(cx, frame, state.indexReg)
                    val lexical = frame.scope as NativeWith
                    if (lexical.isObjectEnvironment) throw Kit.codeBug()
                    ScriptableObject.defineProperty(lexical.prototype!!, function.functionName, function, ScriptableObject.PERMANENT)
                    return null
                }
                Icode_RESULT_SAVE -> {
                    val local = state.indexReg + frame.idata.itsMaxVars
                    stack[local] = frame.result
                    sDbl[local] = frame.resultDbl
                    return null
                }
                Icode_RESULT_RESTORE -> {
                    val local = state.indexReg + frame.idata.itsMaxVars
                    frame.result = stack[local]
                    frame.resultDbl = sDbl[local]
                    return null
                }
                Icode_ANNEX_B_COPY -> {
                    ScriptRuntime.copyAnnexBFunction(cx, frame.scope!!, state.stringReg!!)
                    return null
                }
                Icode_CREATE_ITERATION_SCOPE -> {
                    val previous = frame.scope as NativeWith
                    if (previous.isObjectEnvironment) throw Kit.codeBug()
                    val bindings = frame.idata.literalIds!![state.indexReg] as Array<*>
                    val next = NativeObject()
                    for (binding in bindings) {
                        val name = binding as String
                        next.defineProperty(name, ScriptableObject.getProperty(previous.prototype!!, name), ScriptableObject.PERMANENT)
                    }
                    frame.scope = NativeWith.create(previous.parentScope, next, false)
                    return null
                }
                else -> throw Kit.codeBug("Unknown icode $op")
            }
        }

        /** The less frequent ways to reach a variable or a property. */
        private fun executeAccess(cx: Context, frame: CallFrame, state: InterpreterState, op: Int): NewState? {
            val stack = frame.stack
            val sDbl = frame.sDbl
            when (op) {
                Token.IN, Token.INSTANCEOF -> {
                    var rhs = stack[state.stackTop]
                    if (rhs === DBL_MRK) rhs = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    var lhs = stack[--state.stackTop]
                    if (lhs === DBL_MRK) lhs = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    stack[state.stackTop] = if (op == Token.IN) ScriptRuntime.`in`(lhs, rhs, cx) else ScriptRuntime.instanceOf(lhs, rhs, cx)
                    return null
                }
                Token.STRING_CONCAT -> {
                    var rhs = stack[state.stackTop]
                    var lhs = stack[state.stackTop - 1]
                    if (rhs === DBL_MRK) rhs = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    if (lhs === DBL_MRK) lhs = ScriptRuntime.wrapNumber(sDbl[state.stackTop - 1])
                    stack[state.stackTop - 1] = ScriptRuntime.concat(lhs, rhs)
                    --state.stackTop
                    return null
                }
                Icode_SETCONST -> {
                    var rhs = stack[state.stackTop]
                    if (rhs === DBL_MRK) rhs = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    val lhs = stack[state.stackTop - 1] as Scriptable
                    stack[state.stackTop - 1] = ScriptRuntime.setConst(lhs, rhs, cx, state.stringReg!!)
                    --state.stackTop
                    return null
                }
                Token.DELPROP, Icode_DELNAME -> {
                    var rhs = stack[state.stackTop]
                    if (rhs === DBL_MRK) rhs = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    --state.stackTop
                    var lhs = stack[state.stackTop]
                    if (lhs === DBL_MRK) lhs = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    stack[state.stackTop] = ScriptRuntime.delete(lhs, rhs, cx, frame.scope!!, op == Icode_DELNAME)
                    return null
                }
                Icode_DELPROP_SUPER -> {
                    state.stackTop -= 1
                    stack[state.stackTop] = false
                    ScriptRuntime.throwDeleteOnSuperPropertyNotAllowed()
                }
                Token.GETPROPNOWARN -> {
                    var lhs = stack[state.stackTop]
                    if (lhs === DBL_MRK) lhs = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    stack[state.stackTop] = ScriptRuntime.getObjectPropNoWarn(lhs, state.stringReg!!, cx, frame.scope!!)
                    return null
                }
                Token.GETPROP_SUPER, Token.GETPROPNOWARN_SUPER -> {
                    val superObject = stack[state.stackTop]
                    if (superObject === DBL_MRK) throw Kit.codeBug()
                    stack[state.stackTop] = ScriptRuntime.getSuperProp(superObject, state.stringReg!!, cx, frame.scope!!, superThis(frame), op == Token.GETPROPNOWARN_SUPER)
                    return null
                }
                Token.SETPROP_SUPER -> {
                    var rhs = stack[state.stackTop]
                    if (rhs === DBL_MRK) rhs = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    val superObject = stack[state.stackTop - 1]
                    if (superObject === DBL_MRK) throw Kit.codeBug()
                    stack[--state.stackTop] = ScriptRuntime.setSuperProp(superObject, state.stringReg!!, rhs, cx, frame.scope!!, superThis(frame))
                    return null
                }
                Icode_PROP_INC_DEC -> {
                    var lhs = stack[state.stackTop]
                    if (lhs === DBL_MRK) lhs = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    stack[state.stackTop] = ScriptRuntime.propIncrDecr(lhs, state.stringReg!!, cx, frame.scope!!, frame.idata.itsICode[frame.pc].toInt())
                    ++frame.pc
                    return null
                }
                Token.GETELEM_SUPER -> {
                    val superObject = stack[--state.stackTop]
                    if (superObject === DBL_MRK) throw Kit.codeBug()
                    val id = stack[state.stackTop + 1]
                    stack[state.stackTop] =
                        if (id !== DBL_MRK) ScriptRuntime.getSuperElem(superObject, id, cx, frame.scope!!, superThis(frame))
                        else ScriptRuntime.getSuperIndex(superObject, sDbl[state.stackTop + 1], cx, frame.scope!!, superThis(frame))
                    return null
                }
                Token.SETELEM_SUPER -> {
                    var rhs = stack[state.stackTop]
                    if (rhs === DBL_MRK) rhs = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    state.stackTop -= 2
                    val superObject = stack[state.stackTop]
                    if (superObject === DBL_MRK) throw Kit.codeBug()
                    val id = stack[state.stackTop + 1]
                    stack[state.stackTop] =
                        if (id !== DBL_MRK) ScriptRuntime.setSuperElem(superObject, id, rhs, cx, frame.scope!!, superThis(frame))
                        else ScriptRuntime.setSuperIndex(superObject, sDbl[state.stackTop + 1], rhs, cx, frame.scope!!, superThis(frame))
                    return null
                }
                Icode_ELEM_INC_DEC -> {
                    var rhs = stack[state.stackTop]
                    if (rhs === DBL_MRK) rhs = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    --state.stackTop
                    var lhs = stack[state.stackTop]
                    if (lhs === DBL_MRK) lhs = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    stack[state.stackTop] = ScriptRuntime.elemIncrDecr(lhs, rhs, cx, frame.scope!!, frame.idata.itsICode[frame.pc].toInt())
                    ++frame.pc
                    return null
                }
                Token.GET_REF -> {
                    stack[state.stackTop] = ScriptRuntime.refGet(stack[state.stackTop] as Ref, cx)
                    return null
                }
                Token.SET_REF -> {
                    var value = stack[state.stackTop]
                    if (value === DBL_MRK) value = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    val ref = stack[state.stackTop - 1] as Ref
                    stack[--state.stackTop] = ScriptRuntime.refSet(ref, value, cx, frame.scope!!)
                    return null
                }
                Token.DEL_REF -> {
                    stack[state.stackTop] = ScriptRuntime.refDel(stack[state.stackTop] as Ref, cx)
                    return null
                }
                Icode_REF_INC_DEC -> {
                    stack[state.stackTop] = ScriptRuntime.refIncrDecr(stack[state.stackTop] as Ref, cx, frame.scope!!, frame.idata.itsICode[frame.pc].toInt())
                    ++frame.pc
                    return null
                }
                Icode_OPTIONAL_CALL_LOOKUP -> {
                    val value = (stack[state.stackTop] as ScriptRuntime.LookupResult).result
                    if (value == null || Undefined.isUndefined(value) || value === Scriptable.NOT_FOUND) {
                        stack[state.stackTop] = null
                    }
                    return null
                }
                Icode_NAME_AND_THIS_OPTIONAL -> {
                    stack[++state.stackTop] = ScriptRuntime.getNameAndThisOptional(state.stringReg!!, cx, frame.scope!!)
                    return null
                }
                Icode_PROP_AND_THIS_OPTIONAL -> {
                    var obj = stack[state.stackTop]
                    if (obj === DBL_MRK) obj = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    stack[state.stackTop] = ScriptRuntime.getPropAndThisOptional(obj, state.stringReg!!, cx, frame.scope!!)
                    return null
                }
                Icode_VALUE_AND_THIS, Icode_VALUE_AND_THIS_OPTIONAL -> {
                    var value = stack[state.stackTop]
                    if (value === DBL_MRK) value = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    stack[state.stackTop] =
                        if (op == Icode_VALUE_AND_THIS) ScriptRuntime.getValueAndThis(value, cx) else ScriptRuntime.getValueAndThisOptional(value, cx)
                    return null
                }
                Icode_TYPEOFNAME -> {
                    stack[++state.stackTop] = ScriptRuntime.typeofName(frame.scope!!, state.stringReg!!)
                    return null
                }
                Icode_NAME_INC_DEC -> {
                    stack[++state.stackTop] = ScriptRuntime.nameIncrDecr(frame.scope!!, state.stringReg!!, cx, frame.idata.itsICode[frame.pc].toInt())
                    ++frame.pc
                    return null
                }
                Icode_SETCONSTVAR1, Icode_SETCONSTVAR -> {
                    if (op == Icode_SETCONSTVAR1) state.indexReg = frame.idata.itsICode[frame.pc++].toInt()
                    val varAttributes = frame.varSource.stackAttributes
                    val vars = frame.varSource.stack
                    val varDbls = frame.varSource.sDbl
                    if ((varAttributes[state.indexReg].toInt() and ScriptableObject.READONLY) == 0) {
                        throw ScriptRuntime.typeErrorById("msg.var.redecl", frame.fnOrScript.descriptor!!.getParamOrVarName(state.indexReg))
                    }
                    if ((varAttributes[state.indexReg].toInt() and ScriptableObject.UNINITIALIZED_CONST) != 0) {
                        vars[state.indexReg] = stack[state.stackTop]
                        varAttributes[state.indexReg] = (varAttributes[state.indexReg].toInt() and ScriptableObject.UNINITIALIZED_CONST.inv()).toByte()
                        varDbls[state.indexReg] = sDbl[state.stackTop]
                    }
                    return null
                }
                Token.SUPER -> {
                    // A super property reference asks for `this` first, so in a derived class
                    // constructor before super() it is a ReferenceError ahead of anything else in
                    // the expression (ECMAScript 2015, 12.3.5.1).
                    frame.thisBinding?.get()
                    val homeObject = frame.fnOrScript.homeObject
                    stack[++state.stackTop] = if (homeObject == null) Undefined.instance else homeObject.prototype
                    return null
                }
                Token.REF_SPECIAL -> {
                    var obj = stack[state.stackTop]
                    if (obj === DBL_MRK) obj = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    stack[state.stackTop] = ScriptRuntime.specialRef(obj, state.stringReg!!, cx, frame.scope!!)
                    return null
                }
                Token.REF_MEMBER, Token.REF_NS_MEMBER, Token.REF_NAME, Token.REF_NS_NAME,
                Icode_ENTERDQ, Icode_LEAVEDQ, Token.DEFAULTNAMESPACE, Token.ESCXMLATTR, Token.ESCXMLTEXT ->
                    throw ScriptRuntime.typeError("XML is not available")
                Icode_INITCONST -> {
                    // A const a loop declares takes the value of this pass, even if an earlier
                    // pass already bound it.
                    var rhs = stack[state.stackTop]
                    if (rhs === DBL_MRK) rhs = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    val lhs = stack[state.stackTop - 1] as Scriptable
                    stack[state.stackTop - 1] = ScriptRuntime.initConst(lhs, rhs, state.stringReg!!)
                    --state.stackTop
                    return null
                }
                Icode.Icode_INIT_LEXICAL, Icode.Icode_RESET_LEXICAL -> {
                    var rhs = stack[state.stackTop]
                    if (rhs === DBL_MRK) rhs = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    val lhs = stack[state.stackTop - 1] as Scriptable?
                    if (op == Icode.Icode_INIT_LEXICAL) {
                        stack[state.stackTop - 1] = ScriptRuntime.initLexical(lhs, rhs, cx, frame.scope!!, state.stringReg!!)
                    } else {
                        ScriptRuntime.resetLexical(lhs, state.stringReg!!)
                        stack[state.stackTop - 1] = Undefined.instance
                    }
                    --state.stackTop
                    return null
                }
                Icode.Icode_INIT_LEXICAL_VAR -> {
                    val source = frame.varSource
                    source.stack[state.indexReg] = stack[state.stackTop]
                    source.sDbl[state.indexReg] = sDbl[state.stackTop]
                    return null
                }
                Icode.Icode_RESET_LEXICAL_VAR -> {
                    // The value the reset was compiled with stays on the stack, as a SETVAR's does.
                    val source = frame.varSource
                    source.stack[state.indexReg] = UniqueTag.UNINITIALIZED
                    val attributes = source.stackAttributes[state.indexReg].toInt()
                    if ((attributes and ScriptableObject.READONLY) != 0) {
                        source.stackAttributes[state.indexReg] = (attributes or ScriptableObject.UNINITIALIZED_CONST).toByte()
                    }
                    return null
                }
                Icode_INITCONSTVAR -> {
                    val source = frame.varSource
                    source.stack[state.indexReg] = stack[state.stackTop]
                    source.sDbl[state.indexReg] = sDbl[state.stackTop]
                    source.stackAttributes[state.indexReg] =
                        (ScriptableObject.CONST and ScriptableObject.UNINITIALIZED_CONST.inv()).toByte()
                    return null
                }
                Icode.Icode_SUPER_PROP_AND_THIS -> {
                    stack[state.stackTop] = ScriptRuntime.getSuperAndThis(stack[state.stackTop], state.stringReg!!, cx, frame.scope!!, superThis(frame))
                    return null
                }
                Icode.Icode_SUPER_ELEM_AND_THIS -> {
                    var id = stack[state.stackTop]
                    if (id === DBL_MRK) id = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    --state.stackTop
                    stack[state.stackTop] = ScriptRuntime.getSuperAndThis(stack[state.stackTop], id, cx, frame.scope!!, superThis(frame))
                    return null
                }
                Icode.Icode_SUPER_PROP_INC_DEC -> {
                    stack[state.stackTop] = ScriptRuntime.superIncrDecr(stack[state.stackTop], state.stringReg!!, cx, frame.scope!!, superThis(frame), frame.idata.itsICode[frame.pc].toInt())
                    ++frame.pc
                    return null
                }
                Icode.Icode_SUPER_ELEM_INC_DEC -> {
                    var id = stack[state.stackTop]
                    if (id === DBL_MRK) id = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    --state.stackTop
                    stack[state.stackTop] = ScriptRuntime.superIncrDecr(stack[state.stackTop], ScriptRuntime.toPropertyKey(id), cx, frame.scope!!, superThis(frame), frame.idata.itsICode[frame.pc].toInt())
                    ++frame.pc
                    return null
                }
                else -> throw Kit.codeBug("Unknown icode $op")
            }
        }

        /** Instructions that make an object, a function or a class, and calls with a spread argument. */
        private fun executeMake(cx: Context, frame: CallFrame, state: InterpreterState, op: Int): NewState? {
            val stack = frame.stack
            val sDbl = frame.sDbl
            when (op) {
                Token.BIGINT -> {
                    stack[++state.stackTop] = state.bigIntReg
                    return null
                }
                // Class definitions and super() calls run once per class or per construction, so
                // they live here, out of the hot dispatch method.
                Icode_CLASS_BEGIN -> {
                    // The index is one past the constructor's for a class with a name of its own.
                    val bindingName = if (state.indexReg > 0) frame.fnOrScript.descriptor!!.getFunction(state.indexReg - 1).name else null
                    val builder = ClassRuntime.begin(frame.scope!!, bindingName)
                    frame.scope = builder.classScope
                    stack[++state.stackTop] = builder
                    return null
                }
                Icode.Icode_CLASS_PRIVATE_NAMES -> {
                    @Suppress("UNCHECKED_CAST")
                    val names = frame.idata.literalIds!![state.indexReg] as Array<String>
                    frame.scope = ClassRuntime.privateScope(frame.scope!!, names)
                    return null
                }
                Icode_CLASS_CTOR -> {
                    val flags = 0xFF and frame.idata.itsICode[frame.pc].toInt()
                    ++frame.pc
                    val hasHeritage = (flags and Node.CLASS_HAS_HERITAGE) != 0
                    var superclass: Any? = null
                    if (hasHeritage) {
                        superclass = stack[state.stackTop]
                        if (superclass === DBL_MRK) superclass = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                        --state.stackTop
                    }
                    val builder = stack[state.stackTop] as ClassBuilder
                    if (hasHeritage) ClassRuntime.heritage(cx, builder, superclass)
                    val proto = ClassRuntime.newPrototype(builder)
                    val desc = frame.fnOrScript.descriptor!!.getFunction(state.indexReg)
                    val f = JSFunction(cx, frame.scope!!, desc, frame.thisObj, proto)
                    ClassRuntime.defineConstructor(builder, f, hasHeritage)
                    return null
                }
                Icode_CLASS_ELEMENT -> {
                    val flags = 0xFF and frame.idata.itsICode[frame.pc].toInt()
                    ++frame.pc
                    var key: Any? = null
                    if ((flags and Icode.CLASS_ELEMENT_KIND_MASK) != Icode.CLASS_ELEMENT_STATIC_BLOCK) {
                        key = stack[state.stackTop]
                        if (key === DBL_MRK) key = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                        --state.stackTop
                    }
                    val builder = stack[state.stackTop] as ClassBuilder
                    var fn: JSFunction? = null
                    if ((flags and Icode.CLASS_ELEMENT_HAS_FUNCTION) != 0) {
                        val home: Scriptable = if ((flags and Icode.CLASS_ELEMENT_STATIC) != 0) builder.constructor else builder.prototype
                        fn = createMethod(cx, frame, state.indexReg, home)
                    }
                    ClassRuntime.defineElement(cx, builder, flags, key, fn)
                    return null
                }
                Icode_CLASS_END -> {
                    val builder = stack[state.stackTop] as ClassBuilder
                    frame.scope = builder.outerScope
                    stack[state.stackTop] = ClassRuntime.end(cx, builder)
                    return null
                }
                Icode_SUPER_CTOR -> {
                    stack[++state.stackTop] = frame.thisBinding!!.function.prototype
                    return null
                }
                Icode_SUPER_CALL, Icode_SUPER_CALL_SPREAD -> {
                    if (state.instructionCounting) addInvocationCount(cx, frame)
                    val args: Array<Any?>
                    if (op == Icode_SUPER_CALL_SPREAD) {
                        args = ScriptRuntime.getApplyArguments(cx, stack[state.stackTop])
                        --state.stackTop
                    } else {
                        state.stackTop -= state.indexReg
                        args = getArgsArray(stack, sDbl, state.stackTop + 1, state.indexReg)
                    }
                    val binding = frame.thisBinding!!
                    val result = ClassRuntime.superConstruct(cx, frame.scope!!, stack[state.stackTop], args, binding.newTarget)
                    binding.bind(result)
                    ClassRuntime.initializeInstanceElements(cx, result, binding.function)
                    stack[state.stackTop] = result
                    return null
                }
                Icode_CALL_SPREAD -> {
                    // The arguments were built into an array, because a spread made their number
                    // a runtime matter. The stack holds the callee and its `this` under it.
                    val callOp = when (state.indexReg) {
                        Icode.CALL_SPREAD_ON_SUPER -> Icode_CALL_ON_SUPER
                        Icode.CALL_SPREAD_TAIL -> Icode_TAIL_CALL
                        Icode.CALL_SPREAD_REF -> Token.REF_CALL
                        else -> Token.CALL
                    }
                    return doCall(cx, frame, state, callOp, takeSpreadArguments(cx, frame, state))
                }
                Icode_NEW_SPREAD -> {
                    return doNew(cx, frame, state, Token.NEW, takeSpreadArguments(cx, frame, state))
                }
                Icode_SPREAD -> {
                    var source = stack[state.stackTop]
                    // A number lives in the parallel double stack, so it needs unwrapping before
                    // anything reads it as a value.
                    if (source === DBL_MRK) source = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    --state.stackTop
                    val store = stack[state.stackTop] as NewLiteralStorage
                    // The position in the source, which only an array with holes has a use for.
                    store.spread(cx, frame.scope!!, source, if (store.hasSkipIndexes()) state.indexReg else 0)
                    return null
                }
                Icode_CLOSURE_EXPR -> {
                    stack[++state.stackTop] = createClosure(cx, frame, state.indexReg)
                    return null
                }
                Icode_METHOD_EXPR -> {
                    val homeObject = stack[state.stackTop - 1] as Scriptable
                    stack[++state.stackTop] = createMethod(cx, frame, state.indexReg, homeObject)
                    return null
                }
                Icode.Icode_DYNAMIC_IMPORT -> {
                    var options = stack[state.stackTop]
                    if (options === DBL_MRK) options = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    stack[state.stackTop--] = null
                    var specifier = stack[state.stackTop]
                    if (specifier === DBL_MRK) specifier = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    stack[state.stackTop] = Modules.importDynamically(cx, frame.scope!!, frame.fnOrScript.descriptor!!.referrer, specifier, options)
                    return null
                }
                Token.REGEXP -> {
                    stack[++state.stackTop] = ScriptRuntime.wrapRegExp(cx, frame.scope!!, frame.idata.itsRegExpLiterals!![state.indexReg]!!)
                    return null
                }
                Icode_TEMPLATE_LITERAL_CALLSITE -> {
                    stack[++state.stackTop] = ScriptRuntime.getTemplateLiteralCallSite(cx, frame.scope!!, frame.idata.itsTemplateLiterals!!, state.indexReg)
                    return null
                }
                Icode_LITERAL_NEW_OBJECT -> {
                    ++frame.pc
                    ++state.stackTop
                    stack[state.stackTop] = cx.newObject(frame.scope!!)
                    ++state.stackTop
                    if (state.indexReg < 0) {
                        stack[state.stackTop] = NewLiteralStorage.create(cx, -state.indexReg - 1, true)
                    } else {
                        @Suppress("UNCHECKED_CAST")
                        val ids = frame.idata.literalIds!![state.indexReg] as Array<Any?>?
                        val copyArray = frame.idata.itsICode[frame.pc].toInt() != 0
                        stack[state.stackTop] = NewLiteralStorage.create(cx, if (copyArray) ids!!.copyOf() else ids)
                    }
                    return null
                }
                Icode_LITERAL_NEW_ARRAY -> {
                    val storage = NewLiteralStorage.create(cx, state.indexReg, false)
                    var skipIdx = 0xFF and frame.idata.itsICode[frame.pc].toInt()
                    ++frame.pc
                    if (skipIdx == Icode.WIDE_OPERAND) {
                        skipIdx = getInt(frame.idata.itsICode, frame.pc)
                        frame.pc += 4
                    }
                    if (skipIdx > 0) storage.setSkipIndexes(frame.idata.literalIds!![skipIdx - 1] as IntArray)
                    stack[++state.stackTop] = storage
                    return null
                }
                Icode_LITERAL_SET -> {
                    var value = stack[state.stackTop]
                    if (value === DBL_MRK) value = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    --state.stackTop
                    (stack[state.stackTop] as NewLiteralStorage).pushValue(value)
                    return null
                }
                Icode_LITERAL_GETTER -> {
                    val value = stack[state.stackTop]
                    --state.stackTop
                    (stack[state.stackTop] as NewLiteralStorage).pushGetter(value)
                    return null
                }
                Icode_LITERAL_SETTER -> {
                    val value = stack[state.stackTop]
                    --state.stackTop
                    (stack[state.stackTop] as NewLiteralStorage).pushSetter(value)
                    return null
                }
                Icode.Icode_LITERAL_PROTO -> {
                    var value = stack[state.stackTop]
                    if (value === DBL_MRK) value = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    --state.stackTop
                    (stack[state.stackTop] as NewLiteralStorage).pushPrototype(value)
                    return null
                }
                Icode_LITERAL_KEY_SET -> {
                    var key = stack[state.stackTop]
                    if (key === DBL_MRK) key = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                    --state.stackTop
                    (stack[state.stackTop] as NewLiteralStorage).pushKey(key)
                    return null
                }
                Token.OBJECTLIT -> {
                    val store = stack[state.stackTop] as NewLiteralStorage
                    --state.stackTop
                    val obj = stack[state.stackTop] as Scriptable
                    ScriptRuntime.fillObjectLiteral(obj, store.keys, store.values, store.getterSetters, cx, frame.scope!!)
                    return null
                }
                Token.ARRAYLIT, Icode_SPARE_ARRAYLIT -> {
                    val store = stack[state.stackTop] as NewLiteralStorage
                    var skipIndexes: IntArray? = null
                    if (op == Icode_SPARE_ARRAYLIT) {
                        skipIndexes = store.adjustedSkipIndexes ?: frame.idata.literalIds!![state.indexReg] as IntArray
                    }
                    stack[state.stackTop] = ScriptRuntime.newArrayLiteral(store.values, skipIndexes, cx, frame.scope!!)
                    return null
                }
                Icode_REG_BIGINT_C0, Icode_REG_BIGINT_C1, Icode_REG_BIGINT_C2, Icode_REG_BIGINT_C3 -> {
                    state.bigIntReg = frame.idata.itsBigIntTable[Icode_REG_BIGINT_C0 - op]
                    return null
                }
                Icode_REG_BIGINT1 -> {
                    state.bigIntReg = frame.idata.itsBigIntTable[0xFF and frame.idata.itsICode[frame.pc].toInt()]
                    ++frame.pc
                    return null
                }
                Icode_REG_BIGINT2 -> {
                    state.bigIntReg = frame.idata.itsBigIntTable[getIndex(frame.idata.itsICode, frame.pc)]
                    frame.pc += 2
                    return null
                }
                Icode_REG_BIGINT4 -> {
                    state.bigIntReg = frame.idata.itsBigIntTable[getInt(frame.idata.itsICode, frame.pc)]
                    frame.pc += 4
                    return null
                }
                else -> throw Kit.codeBug("Unknown icode $op")
            }
        }

        /**
         * `o[k] += v` reads and writes with one key, so an object as the key becomes a string or
         * symbol before both. A base that is undefined or null fails first, without the conversion.
         */
        private fun convertSharedKey(stack: Array<Any?>, top: Int) {
            val base = stack[top - 1]
            if (base != null && !Undefined.isUndefined(base) && !Undefined.isUndefined(stack[top])) stack[top] = ScriptRuntime.toPropertyKey(stack[top])
        }

        private fun putNumber(stack: Array<Any?>, sDbl: DoubleArray, top: Int, result: Any) {
            if (result is KBigInt) {
                stack[top] = result
            } else {
                stack[top] = DBL_MRK
                sDbl[top] = ScriptRuntime.numericToDouble(result)
            }
        }

        private fun doEquals(state: InterpreterState, stack: Array<Any?>, sDbl: DoubleArray): Boolean {
            val rhs = stack[state.stackTop--]
            val lhs = stack[state.stackTop]
            return if (rhs === DBL_MRK) {
                if (lhs === DBL_MRK) sDbl[state.stackTop] == sDbl[state.stackTop + 1]
                else ScriptRuntime.eqNumber(sDbl[state.stackTop + 1], lhs)
            } else if (lhs === DBL_MRK) {
                ScriptRuntime.eqNumber(sDbl[state.stackTop], rhs)
            } else {
                ScriptRuntime.eq(lhs, rhs)
            }
        }

        private fun doShallowEquals(state: InterpreterState, stack: Array<Any?>, sDbl: DoubleArray): Boolean {
            val rhs = stack[state.stackTop--]
            val lhs = stack[state.stackTop]
            return if (rhs === DBL_MRK) {
                val rDbl = sDbl[state.stackTop + 1]
                if (lhs === DBL_MRK) rDbl == sDbl[state.stackTop]
                else if (lhs is Number && lhs !is KBigInt) rDbl == lhs.toDouble()
                else false
            } else if (lhs === DBL_MRK) {
                val ldbl = sDbl[state.stackTop]
                if (rhs is Number && rhs !is KBigInt) ldbl == rhs.toDouble() else false
            } else {
                ScriptRuntime.shallowEq(lhs, rhs)
            }
        }

        private fun doAdd(cx: Context, frame: CallFrame, state: InterpreterState) {
            val stack = frame.stack
            val sDbl = frame.sDbl
            var rhs = stack[state.stackTop]
            var lhs = stack[--state.stackTop]
            val d: Double
            val leftRightOrder: Boolean
            if (rhs === DBL_MRK) {
                d = sDbl[state.stackTop + 1]
                if (lhs === DBL_MRK) {
                    sDbl[state.stackTop] += d
                    return
                }
                leftRightOrder = true
            } else if (lhs === DBL_MRK) {
                d = sDbl[state.stackTop]
                lhs = rhs
                leftRightOrder = false
            } else {
                if (lhs is Scriptable || rhs is Scriptable) {
                    stack[state.stackTop] = ScriptRuntime.add(lhs, rhs, cx)
                } else if (lhs is CharSequence) {
                    stack[state.stackTop] =
                        if (rhs is CharSequence) ConsString(lhs, rhs) else ConsString(lhs, ScriptRuntime.toCharSequence(rhs))
                } else if (rhs is CharSequence) {
                    stack[state.stackTop] = ConsString(ScriptRuntime.toCharSequence(lhs), rhs)
                } else {
                    val lNum = if (lhs is Number || lhs is KBigInt) lhs else ScriptRuntime.toNumeric(lhs)
                    val rNum = if (rhs is Number || rhs is KBigInt) rhs else ScriptRuntime.toNumeric(rhs)
                    if (lNum is KBigInt && rNum is KBigInt) {
                        stack[state.stackTop] = ScriptRuntime.add(lNum, rNum, cx)
                    } else if (lNum is KBigInt || rNum is KBigInt) {
                        throw ScriptRuntime.typeErrorById("msg.cant.convert.to.number", "BigInt")
                    } else {
                        stack[state.stackTop] = DBL_MRK
                        sDbl[state.stackTop] = ScriptRuntime.numericToDouble(lNum) + ScriptRuntime.numericToDouble(rNum)
                    }
                }
                return
            }
            if (lhs is Scriptable) {
                rhs = ScriptRuntime.wrapNumber(d)
                if (!leftRightOrder) {
                    val tmp = lhs
                    lhs = rhs
                    rhs = tmp
                }
                stack[state.stackTop] = ScriptRuntime.add(lhs, rhs, cx)
            } else if (lhs is CharSequence) {
                val rstr: CharSequence = ScriptRuntime.numberToString(d, 10)
                stack[state.stackTop] = if (leftRightOrder) ConsString(lhs, rstr) else ConsString(rstr, lhs)
            } else {
                val lNum = if (lhs is Number || lhs is KBigInt) lhs else ScriptRuntime.toNumeric(lhs)
                if (lNum is KBigInt) throw ScriptRuntime.typeErrorById("msg.cant.convert.to.number", "BigInt")
                stack[state.stackTop] = DBL_MRK
                sDbl[state.stackTop] = ScriptRuntime.numericToDouble(lNum) + d
            }
        }

        private fun doVarIncDec(frame: CallFrame, state: InterpreterState) {
            val varAttributes = frame.varSource.stackAttributes
            val vars = frame.varSource.stack
            val varDbls = frame.varSource.sDbl
            ++state.stackTop
            val incrDecrMask = frame.idata.itsICode[frame.pc].toInt()
            val varValue = vars[state.indexReg]
            if (varValue === UniqueTag.UNINITIALIZED) throw uninitializedVarError(frame, state.indexReg)
            var d = 0.0
            var bi: KBigInt? = null
            if (varValue === DBL_MRK) {
                d = varDbls[state.indexReg]
            } else {
                val num = ScriptRuntime.toNumeric(varValue)
                if (num is KBigInt) bi = num else d = ScriptRuntime.numericToDouble(num)
            }
            val post = (incrDecrMask and Node.POST_FLAG) != 0
            // Only a const is read-only in a frame, and ++ or -- on one is a TypeError once its
            // operand has been converted.
            if ((varAttributes[state.indexReg].toInt() and ScriptableObject.READONLY) != 0) {
                throw constVarAssignError(frame, state.indexReg)
            }
            if (bi == null) {
                val d2 = if ((incrDecrMask and Node.DECR_FLAG) == 0) d + 1.0 else d - 1.0
                if (varValue !== DBL_MRK) vars[state.indexReg] = DBL_MRK
                varDbls[state.indexReg] = d2
                frame.stack[state.stackTop] = DBL_MRK
                frame.sDbl[state.stackTop] = if (post) d else d2
            } else {
                ScriptRuntime.pass(bi)
                val result = if ((incrDecrMask and Node.DECR_FLAG) == 0) ScriptRuntime.checked(bi.add(KBigInt.ONE)) else ScriptRuntime.checked(bi.subtract(KBigInt.ONE))
                vars[state.indexReg] = result
                frame.stack[state.stackTop] = if (post) bi else result
            }
            ++frame.pc
        }

        /**
         * A frame marks only its consts read-only, so a write that meets one is an assignment to
         * a const, which ECMAScript 2015, 8.1.1.1.5 makes a TypeError in any mode.
         */
        private fun uninitializedVarError(frame: CallFrame, index: Int): EcmaError =
            ScriptRuntime.uninitializedError(frame.fnOrScript.descriptor!!.getParamOrVarName(index))

        private fun constVarAssignError(frame: CallFrame, index: Int): EcmaError =
            ScriptRuntime.constAssignError(frame.fnOrScript.descriptor!!.getParamOrVarName(index))

        private fun doCallSpecial(cx: Context, frame: CallFrame, state: InterpreterState, op: Int) {
            val stack = frame.stack
            val sDbl = frame.sDbl
            val iCode = frame.idata.itsICode
            val isOptionalChainingCall = op == Icode_CALLSPECIAL_OPTIONAL
            if (state.instructionCounting) addInvocationCount(cx, frame)
            val callType = iCode[frame.pc].toInt() and 0xFF
            val isNew = iCode[frame.pc + 1].toInt() == Icode.CALLSPECIAL_NEW
            val isSpread = iCode[frame.pc + 1].toInt() == Icode.CALLSPECIAL_SPREAD
            val sourceLine = lineOperand(frame, frame.pc + 2)
            if (isNew) {
                state.stackTop -= state.indexReg
                var function = stack[state.stackTop]
                if (function === DBL_MRK) function = ScriptRuntime.wrapNumber(sDbl[state.stackTop])
                val outArgs = getArgsArray(stack, sDbl, state.stackTop + 1, state.indexReg)
                stack[state.stackTop] = ScriptRuntime.newSpecial(cx, function, outArgs, frame.scope!!, callType)
            } else {
                state.stackTop -= state.indexReg
                val result = stack[state.stackTop] as ScriptRuntime.LookupResult?
                val outArgs = if (isSpread) {
                    ScriptRuntime.getApplyArguments(cx, stack[state.stackTop + 1])
                } else {
                    getArgsArray(stack, sDbl, state.stackTop + 1, state.indexReg)
                }
                val function = result?.callable
                stack[state.stackTop] = ScriptRuntime.callSpecial(
                    cx, function, result?.thisObj, outArgs, frame.scope!!, callerThis(frame), callType,
                    frame.fnOrScript.descriptor!!.sourceName, sourceLine, isOptionalChainingCall,
                )
            }
            frame.pc += 4
        }

        /** Pops the array that a list of arguments with a spread was built into. */
        private fun takeSpreadArguments(cx: Context, frame: CallFrame, state: InterpreterState): Array<Any?> =
            ScriptRuntime.getApplyArguments(cx, frame.stack[state.stackTop--])

        /** A call. The arguments are on the stack, or in [spread] when a spread made their number a matter of the run. */
        private fun doCall(cx: Context, frame: CallFrame, state: InterpreterState, op: Int, spread: Array<Any?>? = null): NewState? {
            val stack = frame.stack
            val sDbl = frame.sDbl
            var boundArgs: Array<Any?>? = spread
            var blen = 0
            if (state.instructionCounting) addInvocationCount(cx, frame)
            if (spread == null) {
                state.stackTop -= state.indexReg
            } else {
                blen = spread.size
                state.indexReg = spread.size
            }
            val result = stack[state.stackTop] as ScriptRuntime.LookupResult
            var fun_: Callable? = result.callable
            var funThisObj: Scriptable? = result.thisObj
            val funHomeObj = if (fun_ is BaseFunction) fun_.homeObject else null
            if (op == Icode_CALL_ON_SUPER) {
                funThisObj = thisValue(frame)
                // The method sees the primitive this one was called on.
                if (frame.thisPrimitive != null) ScriptRuntime.markReceiver(funThisObj)
            }
            if (op == Token.REF_CALL) {
                val outArgs = spread ?: getArgsArray(stack, sDbl, state.stackTop + 1, state.indexReg)
                stack[state.stackTop] = ScriptRuntime.callRef(fun_!!, funThisObj, outArgs, cx)
                return null
            }
            var calleeScope = frame.scope!!
            if (frame.useActivation) calleeScope = ScriptableObject.getTopLevelScope(frame.scope!!)
            // Unwrap apply, call and bound functions before deciding how to make the call.
            while (true) {
                if (fun_ is KnownBuiltInFunction) {
                    val kfun = fun_
                    if (BaseFunction.isApplyOrCall(kfun)) {
                        cx.withRealm(kfun.declarationScope!!) {
                            fun_ = ScriptRuntime.getCallable(funThisObj)
                            funThisObj = getApplyThis(cx, stack, sDbl, boundArgs, state.stackTop + 1, state.indexReg, fun_ as Function)
                            if (BaseFunction.isApply(kfun)) {
                                val callArgs = when {
                                    blen > 1 -> ScriptRuntime.getApplyArguments(cx, boundArgs!![1])
                                    state.indexReg < 2 -> ScriptRuntime.emptyArgs
                                    else -> ScriptRuntime.getApplyArguments(cx, stack[state.stackTop - blen + 2])
                                }
                                boundArgs = callArgs
                                blen = callArgs.size
                                state.indexReg = callArgs.size
                            } else if (state.indexReg > 0) {
                                if (state.indexReg > 1 && blen == 0) {
                                    stack.copyInto(stack, state.stackTop + 1, state.stackTop + 2, state.stackTop + 1 + state.indexReg)
                                    sDbl.copyInto(sDbl, state.stackTop + 1, state.stackTop + 2, state.stackTop + 1 + state.indexReg)
                                } else if (state.indexReg > 1) {
                                    val newBArgs = boundArgs!!.copyOfRange(1, boundArgs.size)
                                    boundArgs = newBArgs
                                    blen = newBArgs.size
                                } else {
                                    boundArgs = arrayOfNulls(0)
                                    blen = 0
                                }
                                state.indexReg--
                            }
                        }
                    } else {
                        break
                    }
                } else if (fun_ is LambdaConstructor || fun_ is LambdaFunction) {
                    break
                } else if (fun_ is BoundFunction) {
                    val bfun = fun_
                    fun_ = bfun.targetFunction
                    funThisObj = bfun.getCallThis(cx, calleeScope)
                    val bArgs = bfun.boundArgs
                    boundArgs = addBoundArgs(boundArgs, bArgs)
                    blen += bArgs.size
                    state.indexReg += bArgs.size
                } else if (fun_ is ScriptRuntime.NoSuchMethodShim) {
                    val nsmfun = fun_
                    val elements = getArgsArray(stack, sDbl, boundArgs, blen, state.stackTop + 1, state.indexReg)
                    fun_ = nsmfun.noSuchMethodMethod
                    boundArgs = arrayOf(nsmfun.methodName, cx.newArray(calleeScope, elements))
                    blen = 2
                    state.indexReg = 2
                } else if (fun_ == null) {
                    throw ScriptRuntime.notFunctionError(null, null)
                } else {
                    break
                }
            }
            if (fun_ is JSFunction && fun_.descriptor.isClassConstructor) {
                cx.withRealm(fun_.declarationScope!!) { throw ScriptRuntime.typeErrorById("msg.class.not.new", fun_.functionName) }
            }
            if (fun_ is JSFunction && fun_.descriptor.code is InterpreterData<*>) {
                val ifun = fun_
                @Suppress("UNCHECKED_CAST")
                val idata = ifun.descriptor.code as InterpreterData<JSFunction>
                // An asm.js module is linked here rather than run, and a call that cannot supply
                // what the module needs falls through to the icode below, which is the same
                // JavaScript.
                val asm = idata.asmModule
                if (asm != null) {
                    val moduleArgs = getArgsArray(stack, sDbl, boundArgs, blen, state.stackTop + 1, state.indexReg)
                    val exports = cx.withRealm(ifun.declarationScope!!) {
                        io.github.yuroyami.kitejs.rhino.asm.AsmLink.link(cx, calleeScope, asm, moduleArgs, ifun.isStrict)
                    }
                    if (exports != null) {
                        frame.savedCallOp = op
                        frame.savedStackTop = state.stackTop
                        stack[state.stackTop] = exports
                        return null
                    }
                }
                var callParentFrame: CallFrame? = frame
                if (op == Icode_TAIL_CALL) {
                    callParentFrame = frame.parentFrame
                    exitFrame(cx, frame, null)
                }
                val calleeFrame = initFrame(
                    cx, calleeScope, ifun.getFunctionThis(funThisObj), funHomeObj, stack, sDbl, boundArgs,
                    state.stackTop + 1, state.indexReg, ifun, idata, callParentFrame, Undefined.instance,
                    frame.previousInterpreterFrame,
                )
                if (op != Icode_TAIL_CALL) {
                    frame.savedStackTop = state.stackTop
                    frame.savedCallOp = op
                }
                state.nextFrame = calleeFrame
                return NewState.ContinueInNextFrame
            }
            frame.savedCallOp = op
            frame.savedStackTop = state.stackTop
            stack[state.stackTop] = fun_.call(cx, calleeScope, funThisObj, getArgsArray(stack, sDbl, boundArgs, blen, state.stackTop + 1, state.indexReg))
            return null
        }

        private fun doNew(cx: Context, frame: CallFrame, state: InterpreterState, op: Int, spread: Array<Any?>? = null): NewState? {
            if (state.instructionCounting) addInvocationCount(cx, frame)
            if (spread == null) state.stackTop -= state.indexReg else state.indexReg = spread.size
            var lhs = frame.stack[state.stackTop]
            if (lhs is JSFunction && lhs.constructorCode is InterpreterData<*> && !(lhs.descriptor.isClassConstructor && lhs.descriptor.isDefaultConstructor)) {
                val f = lhs
                @Suppress("UNCHECKED_CAST")
                val idata = f.constructorCode as InterpreterData<JSFunction>
                val isClass = f.descriptor.isClassConstructor
                if (cx.languageVersion >= Context.VERSION_ES6 && f.homeObject != null && !isClass) {
                    throw ScriptRuntime.typeErrorById("msg.not.ctor", f.functionName)
                }
                // A derived class constructor has no `this` until it calls super(); a base class
                // puts its fields on the new object before the body runs.
                val newInstance = cx.withRealm(f.declarationScope!!) {
                    when {
                        isClass && f.descriptor.isDerivedConstructor -> null
                        isClass -> f.createObject(cx, frame.scope!!)!!.also { ClassRuntime.initializeInstanceElements(cx, it, f) }
                        f.homeObject == null -> f.createObject(cx, frame.scope!!)
                        else -> null
                    }
                }
                val calleeFrame = initFrame(
                    cx, frame.scope!!, newInstance, newInstance, frame.stack, frame.sDbl, spread,
                    state.stackTop + 1, state.indexReg, f, idata, frame, f,
                )
                frame.stack[state.stackTop] = newInstance
                frame.savedStackTop = state.stackTop
                frame.savedCallOp = op
                state.nextFrame = calleeFrame
                return NewState.ContinueInNextFrame
            }
            if (lhs !is Constructable) {
                if (lhs === DBL_MRK) lhs = ScriptRuntime.wrapNumber(frame.sDbl[state.stackTop])
                throw ScriptRuntime.notFunctionError(lhs)
            }
            val outArgs = spread ?: getArgsArray(frame.stack, frame.sDbl, state.stackTop + 1, state.indexReg)
            frame.stack[state.stackTop] = lhs.construct(cx, frame.scope!!, outArgs)
            return null
        }

        // ---- Generators --------------------------------------------------------------------

        private fun generatorCreate(cx: Context, frame: CallFrame) {
            // Back up over the GENERATOR opcode so the first resume lands on it again.
            frame.pc--
            val generatorFrame = captureFrameForGenerator(frame)
            generatorFrame.frozen = true
            val fn = generatorFrame.fnOrScript as JSFunction
            val module = cx.moduleBeingLinked
            if (module != null) {
                // The body runs to the await that linking put at its start, see Parser.parseModule.
                cx.moduleBeingLinked = null
                val activation = cx.currentActivationCall
                ScriptRuntime.exitActivationFunction(cx)
                try {
                    module.started(cx, generatorFrame, frame.scope!!)
                } finally {
                    ScriptRuntime.enterActivationFunction(cx, activation!!)
                }
                return
            }
            if (fn.descriptor.isAsyncFunction) {
                // The call returns the promise once the body has run to its first await.
                val driver = AsyncFunctionDriver(generatorFrame, ScriptableObject.getTopLevelScope(frame.scope!!), fn.descriptor.isStrict, cx)
                frame.result = driver.promise
                // The body enters its activation again as it starts, so the call's own one steps
                // aside until then, or the activation would become its own parent and the caller's
                // be lost.
                val activation = if (fn.descriptor.requiresActivationFrame) cx.currentActivationCall else null
                if (activation != null) ScriptRuntime.exitActivationFunction(cx)
                try {
                    driver.start(cx)
                } finally {
                    if (activation != null) ScriptRuntime.enterActivationFunction(cx, activation)
                }
                return
            }
            frame.result = if (fn.descriptor.isAsync) {
                NativeAsyncGenerator(frame.scope!!, fn, generatorFrame)
            } else if (cx.languageVersion >= Context.VERSION_ES6) {
                ES6Generator(frame.scope!!, fn, generatorFrame)
            } else {
                NativeGenerator(frame.scope!!, fn, generatorFrame)
            }
        }

        private fun captureFrameForGenerator(frame: CallFrame): CallFrame {
            frame.frozen = true
            val result = frame.captureForGenerator()
            frame.frozen = false
            return result
        }

        private fun freezeGenerator(cx: Context, frame: CallFrame, state: InterpreterState, generatorState: GeneratorState, op: Int): Any? {
            // An ES6 generator may yield from a finally block that its return() runs (ECMAScript 2015,
            // 25.3.3.3); the return goes on when the block ends. A JavaScript 1.7 generator may not.
            if (generatorState.operation == NativeGenerator.GENERATOR_CLOSE && !frame.fnOrScript.descriptor!!.isES6Generator) {
                throw ScriptRuntime.typeErrorById("msg.yield.closing")
            }
            frame.frozen = true
            // The yielded value leaves through the return value, not frame.result, which may
            // hold what a return stored before a finally block that yields.
            val yielded = frame.stack[state.stackTop]
            frame.savedStackTop = state.stackTop
            // Back up so the resume lands on the yield again.
            frame.pc--
            ScriptRuntime.exitActivationFunction(cx)
            val result = if (yielded !== DBL_MRK) yielded else ScriptRuntime.wrapNumber(frame.sDbl[state.stackTop])
            return when (op) {
                Icode_YIELD_STAR -> ES6Generator.YieldStarResult(result)
                Icode_AWAIT, Icode.Icode_AWAIT_SETTLED -> AsyncFunctionDriver.AwaitRequest(result)
                else -> if (frame.fnOrScript.descriptor!!.isAsync) NativeAsyncGenerator.YieldRequest(result) else result
            }
        }

        private fun thawGenerator(frame: CallFrame, state: InterpreterState, generatorState: GeneratorState, op: Int): Any? {
            frame.frozen = false
            val sourceLine = lineOperand(frame, frame.pc)
            frame.pc += 2
            if (generatorState.operation == NativeGenerator.GENERATOR_THROW) {
                if (op == Icode.Icode_AWAIT_SETTLED) {
                    frame.stack[state.stackTop] = AsyncFunctionDriver.Rejection(generatorState.value)
                    return Scriptable.NOT_FOUND
                }
                return JavaScriptException(generatorState.value, frame.fnOrScript.descriptor!!.sourceName, sourceLine)
            }
            if (generatorState.operation == NativeGenerator.GENERATOR_CLOSE) return generatorState.value
            if (generatorState.operation != NativeGenerator.GENERATOR_SEND) throw Kit.codeBug()
            if (op == Token.YIELD || op == Icode_YIELD_STAR || op == Icode_AWAIT || op == Icode.Icode_AWAIT_SETTLED) frame.stack[state.stackTop] = generatorState.value
            return Scriptable.NOT_FOUND
        }

        // ---- Frames --------------------------------------------------------------------------

        private fun addBoundArgs(boundArgs: Array<Any?>?, newArgs: Array<Any?>): Array<Any?>? {
            if (newArgs.isEmpty()) return boundArgs
            if (boundArgs == null) return newArgs
            val result = newArgs.copyOf(boundArgs.size + newArgs.size)
            boundArgs.copyInto(result, newArgs.size)
            return result
        }

        /** Moves the frame to the handler at [indexReg] in its exception table. */
        private fun processThrowable(cx: Context, throwable: Any?, frameIn: CallFrame, indexReg: Int, instructionCounting: Boolean): CallFrame {
            var frame = frameIn
            if (indexReg < 0) throw Kit.codeBug()
            if (frame.frozen) frame = frame.cloneFrozen()
            val table = frame.idata.itsExceptionTable!!
            frame.pc = table[indexReg + EXCEPTION_HANDLER_SLOT]
            if (instructionCounting) frame.pcPrevBranch = frame.pc
            frame.savedStackTop = frame.emptyStackTop
            val localShift = frame.idata.itsMaxVars
            val scopeLocal = localShift + table[indexReg + EXCEPTION_SCOPE_SLOT]
            val exLocal = localShift + table[indexReg + EXCEPTION_LOCAL_SLOT]
            frame.scope = frame.stack[scopeLocal] as Scriptable
            frame.stack[exLocal] = throwable
            frame.throwable = null
            return frame
        }

        private fun getApplyThis(cx: Context, stack: Array<Any?>, sDbl: DoubleArray, boundArgs: Array<Any?>?, thisIdx: Int, indexReg: Int, target: Function): Scriptable? {
            val obj: Any?
            if (indexReg != 0) {
                if (boundArgs != null && boundArgs.isNotEmpty()) {
                    obj = boundArgs[0]
                } else {
                    var o = stack[thisIdx]
                    if (o === DBL_MRK) o = ScriptRuntime.wrapNumber(sDbl[thisIdx])
                    obj = o
                }
            } else {
                obj = null
            }
            return ScriptRuntime.getApplyOrCallThis(cx, target.declarationScope ?: cx.currentRealm!!, obj, indexReg, target)
        }

        private fun <T : ScriptOrFn<T>> initFrame(
            cx: Context, callerScope: Scriptable, thisObj: Scriptable?, homeObj: Scriptable?, args: Array<Any?>, argsDbl: DoubleArray?,
            boundArgs: Array<Any?>?, argShift: Int, argCount: Int, fnOrScript: T, code: InterpreterData<T>, parentFrame: CallFrame?,
            newTarget: Any?,
            previousInterpreterFrame: CallFrame? = if (parentFrame == null) cx.lastInterpreterFrame as CallFrame? else parentFrame.previousInterpreterFrame,
        ): CallFrame = cx.withRealm(fnOrScript.declarationScope ?: callerScope) {
            val frame = CallFrame(cx, thisObj, fnOrScript, code, parentFrame, previousInterpreterFrame, cx.currentRealm!!)
            val desc = fnOrScript.descriptor!!
            when {
                desc.functionType == FunctionNode.ARROW_FUNCTION -> {
                    // An arrow function sees the new.target and `this` of the code it was made in.
                    val fn = fnOrScript as JSFunction
                    frame.newTarget = fn.lexicalNewTarget
                    frame.thisBinding = fn.lexicalThisBinding
                }
                desc.functionType != 0 -> {
                    frame.newTarget = newTarget
                    if (desc.isDerivedConstructor && newTarget is Scriptable) frame.thisBinding = ThisBinding(fnOrScript as JSFunction, newTarget)
                }
                desc.isEvalFunction -> {
                    // Direct eval code sees those of the function it is called from, which keeps
                    // them on its activation, since a function that calls eval always has one.
                    var s: Scriptable? = callerScope
                    while (s != null && s !is NativeCall) s = s.parentScope
                    if (s is NativeCall) {
                        frame.newTarget = s.newTarget
                        frame.thisBinding = s.thisBinding
                    }
                }
            }
            frame.initializeArgs(cx, callerScope, args, argsDbl, boundArgs, argShift, argCount, homeObj)
            if (desc.functionType != 0) {
                (frame.scope as? NativeCall)?.let {
                    it.newTarget = frame.newTarget
                    it.thisBinding = frame.thisBinding
                }
            }
            enterFrame(cx, frame, args, false)
            frame
        }

        /** GetThisBinding: in a derived class constructor, a ReferenceError until super() runs. */
        private fun thisValue(frame: CallFrame): Scriptable? {
            val binding = frame.thisBinding
            return if (binding != null) binding.get() else frame.thisObj
        }

        /** The receiver of a write to a super property: a primitive `this` is no object to write to. */
        private fun superThis(frame: CallFrame): Any? = frame.thisPrimitive ?: thisValue(frame)

        /** The `this` direct eval code is handed; its own frame asks the binding, if there is one. */
        private fun callerThis(frame: CallFrame): Scriptable? {
            val binding = frame.thisBinding
            if (binding != null) return binding.value ?: Undefined.SCRIPTABLE_UNDEFINED
            // Direct eval code shares the caller's this, so a primitive one stays primitive there.
            if (frame.thisPrimitive != null) ScriptRuntime.markReceiver(frame.thisObj)
            return frame.thisObj
        }

        private fun enterFrame(cx: Context, frame: CallFrame, args: Array<Any?>, continuationRestart: Boolean) {
            if (!frame.fnOrScript.descriptor!!.requiresActivationFrame) return
            var scope = frame.scope ?: throw Kit.codeBug()
            if (continuationRestart) {
                // Coming from initFrame the scope is the NativeCall itself, but restarting a
                // continuation it may be a NativeWith: a continuation captured inside a `with`, or
                // inside a `catch`, which uses a NativeWith of its own to hold the caught value.
                // So the chain is walked down until the call is found.
                while (scope is NativeWith) {
                    val parent = scope.parentScope
                    val caller = frame.parentFrame
                    if (parent == null || (caller != null && caller.scope === parent)) {
                        // No NativeCall before the caller's own scope, which should not happen.
                        throw Kit.codeBug()
                    }
                    scope = parent
                }
            }
            ScriptRuntime.enterActivationFunction(cx, scope)
        }

        private fun exitFrame(cx: Context, frame: CallFrame, throwable: Any?) {
            if (frame.fnOrScript.descriptor!!.requiresActivationFrame) ScriptRuntime.exitActivationFunction(cx)
        }

        private fun setCallResult(frame: CallFrame, callResult: Any?, callResultDbl: Double) {
            if (frame.savedCallOp == Token.CALL || frame.savedCallOp == Icode_CALL_ON_SUPER) {
                frame.stack[frame.savedStackTop] = callResult
                frame.sDbl[frame.savedStackTop] = callResultDbl
            } else if (frame.savedCallOp == Token.NEW) {
                if (callResult is Scriptable) frame.stack[frame.savedStackTop] = callResult
            } else {
                throw Kit.codeBug()
            }
            frame.savedCallOp = 0
        }

        private fun stackInt32(frame: CallFrame, i: Int): Int {
            val x = frame.stack[i]
            return if (x === DBL_MRK) ScriptRuntime.toInt32(frame.sDbl[i]) else ScriptRuntime.toInt32(x)
        }

        private fun stackDouble(frame: CallFrame, i: Int): Double {
            val x = frame.stack[i]
            return if (x !== DBL_MRK) ScriptRuntime.toNumber(x) else frame.sDbl[i]
        }

        private fun doUnsignedShift(frame: CallFrame, state: InterpreterState) {
            val right = state.stackTop
            val stack = frame.stack
            val left = stack[right - 1]
            if (left !== DBL_MRK && left !is Number) {
                // Both operands are converted before a BigInt among them is refused.
                val lNumeric = stackNumeric(frame, right - 1)
                stack[right] = stackNumeric(frame, right)
                stack[right - 1] = lNumeric
            }
            val lDbl = stackDouble(frame, right - 1)
            val rIntValue = stackInt32(frame, right) and 0x1F
            stack[--state.stackTop] = DBL_MRK
            frame.sDbl[state.stackTop] = (ScriptRuntime.toUint32(lDbl) ushr rIntValue).toDouble()
        }

        private fun stackNumeric(frame: CallFrame, i: Int): Any {
            val x = frame.stack[i]
            return if (x !== DBL_MRK) ScriptRuntime.toNumeric(x) else frame.sDbl[i]
        }

        private fun stackBoolean(frame: CallFrame, i: Int): Boolean {
            val x = frame.stack[i]
            return when {
                x is Boolean -> x
                x === DBL_MRK -> {
                    val d = frame.sDbl[i]
                    !d.isNaN() && d != 0.0
                }
                x == null || x === Undefined.instance -> false
                x is KBigInt -> !x.isZero
                x is Number -> {
                    val d = x.toDouble()
                    !d.isNaN() && d != 0.0
                }
                else -> ScriptRuntime.toBoolean(x)
            }
        }

        private fun getArgsArray(stack: Array<Any?>, sDbl: DoubleArray?, shift: Int, count: Int): Array<Any?> =
            getArgsArray(stack, sDbl, null, 0, shift, count)

        private fun getArgsArray(stack: Array<Any?>, sDbl: DoubleArray?, bound: Array<Any?>?, bCount: Int, shiftIn: Int, count: Int): Array<Any?> {
            if (count == 0) return ScriptRuntime.emptyArgs
            val args = arrayOfNulls<Any?>(count)
            for (i in 0 until bCount) args[i] = bound!![i]
            var shift = shiftIn
            for (i in bCount until count) {
                var v = stack[shift]
                if (v === DBL_MRK) v = ScriptRuntime.wrapNumber(sDbl!![shift])
                args[i] = v
                ++shift
            }
            return args
        }

        /**
         * A call costs [INVOCATION_COST] and asks the observer, as a branch does. Upstream only
         * adds the cost, so code that calls without branching, such as Promise reactions that
         * each queue the next, ran without the observer ever hearing of it.
         */
        private fun addInvocationCount(cx: Context, frame: CallFrame) {
            addInstructionCount(cx, frame, INVOCATION_COST)
            frame.pcPrevBranch = frame.pc
        }

        /** The file of the code that runs right now, whose own code can be generated. */
        internal fun currentReferrer(cx: Context): String? = (cx.lastInterpreterFrame as? CallFrame)?.fnOrScript?.descriptor?.referrer

        private fun addInstructionCount(cx: Context, frame: CallFrame, extra: Int) {
            cx.addInstructionCount(frame.pc - frame.pcPrevBranch + extra)
        }

        private fun createClosure(cx: Context, frame: CallFrame, index: Int): JSFunction {
            val desc = frame.fnOrScript.descriptor!!.getFunction(index)
            val isArrow = desc.functionType == FunctionNode.ARROW_FUNCTION
            val homeObject = if (isArrow) frame.fnOrScript.homeObject else null
            if (desc.bindsOwnName) {
                // funcEnv (ECMAScript 2015, 14.1.20): an immutable binding of the name, between
                // the scope the expression runs in and the function's own.
                val env = NativeObject()
                env.parentScope = frame.scope
                val fn = JSFunction(cx, env, desc, frame.thisObj, homeObject)
                env.defineProperty(desc.name!!, fn, ScriptableObject.READONLY or ScriptableObject.PERMANENT)
                return fn
            }
            val fn = JSFunction(cx, frame.scope!!, desc, frame.thisObj, homeObject)
            if (isArrow) {
                fn.lexicalThisBinding = frame.thisBinding
                fn.lexicalThisPrimitive = frame.thisPrimitive
                fn.lexicalNewTarget = frame.newTarget
            }
            return fn
        }

        private fun createMethod(cx: Context, frame: CallFrame, index: Int, homeObject: Scriptable): JSFunction {
            val desc = frame.fnOrScript.descriptor!!.getFunction(index)
            return JSFunction(cx, frame.scope!!, desc, frame.thisObj, homeObject)
        }
    }
}
