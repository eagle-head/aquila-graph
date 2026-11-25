package parsing;

class PortParser {
  int parse(String text) {
    try {
      return Integer.parseInt(text);
    } catch (NumberFormatException invalid) {
      return -1;
    }
  }
}
