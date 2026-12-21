import com.essentialapp.sam.*
fun main(a: Array<String>) {
    val l = Llm("", a[0], "/tmp", 2, "/tmp/ph/librnllama_v8_2_dotprod.so")
    l.load()
    println("MOTORE: " + GgufLiteRt.engine + " RISPOSTA: " + l.complete("x", "[]", "ciao", 10, 60_000)?.length)
}
