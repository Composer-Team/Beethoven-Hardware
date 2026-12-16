package beethoven.cli

import beethoven.{AcceleratorConfig, Manifest}
import io.github.classgraph.ClassGraph

import scala.jdk.CollectionConverters._

/** Locates the user's [[AcceleratorConfig]] subclass on the compile classpath.
  *
  * A project normally contains exactly one. Heterogeneity within a design
  * (multiple core kinds) lives inside the single config's
  * `List[AcceleratorSystemConfig]`. A project that ships several sizes of the
  * same design (e.g. 1-core and 4-core) picks one with `--config <fqcn>`.
  */
object AcceleratorDiscovery {

  def findUnique(srcDir: String, requested: Option[String] = None): AcceleratorConfig = {
    val candidates = scanCandidates()
    requested match {
      case Some(fqcn) =>
        if (!candidates.contains(fqcn))
          Manifest.err(
            s"--config '$fqcn' is not a concrete AcceleratorConfig subclass on the classpath.\n" +
              "  Candidates:\n  " + candidates.mkString("\n  ")
          )
        instantiate(fqcn)
      case None => findOnly(srcDir, candidates)
    }
  }

  private def findOnly(srcDir: String, candidates: List[String]): AcceleratorConfig = {
    candidates match {
      case Nil =>
        Manifest.err(
          s"No AcceleratorConfig subclass found on the classpath.\n" +
            s"  Define one in `$srcDir/`, e.g.:\n" +
            "    class MyDesign extends AcceleratorConfig(List(\n" +
            "      AcceleratorSystemConfig(...)\n" +
            "    ))"
        )
      case single :: Nil =>
        instantiate(single)
      case multiple =>
        Manifest.err(
          "Multiple AcceleratorConfig subclasses found on the classpath:\n  " +
            multiple.mkString("\n  ") +
            "\n\n  Pick one with `--config <fully-qualified class name>`."
        )
    }
  }

  // -- private ---------------------------------------------------------------

  private def scanCandidates(): List[String] = {
    val scan = new ClassGraph()
      .enableClassInfo()
      .scan()
    try {
      val all = scan
        .getSubclasses(classOf[AcceleratorConfig].getName)
        .asScala
        .toList
      // Skip abstract classes (mid-hierarchy bases users may introduce) and
      // framework-shipped concrete subclasses (e.g. AWSF2XDMAWorkarounds in
      // beethoven.Platforms.FPGA.Xilinx.AWS) — those are helpers meant to be
      // composed into the user's `AcceleratorConfig`, not standalone designs.
      all
        .filterNot(_.isAbstract)
        .filterNot(_.getName.startsWith("beethoven."))
        .map(_.getName)
    } finally {
      scan.close()
    }
  }

  private def instantiate(fqcn: String): AcceleratorConfig = {
    val cls =
      try Class.forName(fqcn)
      catch {
        case e: ClassNotFoundException =>
          Manifest.err(
            s"Discovered AcceleratorConfig subclass '$fqcn' but failed to load it: ${e.getMessage}"
          )
      }
    val ctor =
      try cls.getDeclaredConstructor()
      catch {
        case _: NoSuchMethodException =>
          Manifest.err(
            s"AcceleratorConfig subclass '$fqcn' must have a no-arg constructor.\n" +
              "  Use class-level fields instead of constructor params, or pass\n" +
              "  design-time integers via `runMain ... -DKEY=VAL` (see BuildArgs)."
          )
      }
    ctor.setAccessible(true)
    ctor.newInstance().asInstanceOf[AcceleratorConfig]
  }
}
