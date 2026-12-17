import com.essentialapp.sam.*
fun main(a: Array<String>) {
    GgufLiteRt.apiFactory = { ShimLlama(it) }
    val l = Llm("", a[0], "/tmp", 2, a[1])
    l.load()
    val t0 = System.currentTimeMillis()
    println("RISPOSTA: " + l.complete("Rispondi in italiano, breve.", "[]", "Qual è la capitale d'Italia?", 40, 120_000) + " (" + (System.currentTimeMillis() - t0) + " ms)")
}
