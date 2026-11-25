package routing;

class Router {
  static final int NORTH_BEARING = 0;

  int select(Route route) {
    return switch (route) {
      case NORTH -> NORTH_BEARING;
      case EAST -> 90;
      case SOUTH -> 180;
      case WEST -> 270;
    };
  }
}
